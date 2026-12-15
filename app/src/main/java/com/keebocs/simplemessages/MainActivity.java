package com.keebocs.simplemessages;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.role.RoleManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.Manifest;
import android.graphics.Insets;
import android.view.WindowInsets;
import android.view.View;
import android.widget.*;

public class MainActivity extends Activity {
    private LinearLayout messages;
    private TextView status;
    private EditText number, body, search;
    private Spinner simSelector;
    private LinearLayout simControlRow;
    private LinearLayout rootLayout;
    private ScrollView messageScroll;
    private android.content.SharedPreferences appearance() { return getSharedPreferences("appearance", MODE_PRIVATE); }
    private boolean isDarkMode() { return appearance().getBoolean("dark", true); }
    private String visibleScreen = "messages";
    // 0 = standard, 1 = large (default), 2 = extra large.
    private int conversationDisplaySize() {
        return Math.max(0, Math.min(2, appearance().getInt("conversation_display_size", 1)));
    }
    // Never query SMS or Contacts providers while Android is drawing the screen.
    private final java.util.concurrent.ExecutorService dataWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ExecutorService contactWorker =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    private final java.util.Map<String, String> contactNames =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final android.util.LruCache<String, android.graphics.Bitmap> contactPictures =
            new android.util.LruCache<String, android.graphics.Bitmap>(8 * 1024 * 1024) {
                @Override protected int sizeOf(String key, android.graphics.Bitmap bitmap) {
                    return bitmap.getByteCount();
                }
            };
    private int homeLoadVersion = 0;
    private int chatLoadVersion = 0;
    private int contactsLoadVersion = 0;

    @Override protected void onDestroy() {
        homeLoadVersion++;
        chatLoadVersion++;
        contactsLoadVersion++;
        dataWorker.shutdownNow();
        contactWorker.shutdownNow();
        super.onDestroy();
    }
    private static final int PICK_BACKGROUND = 301;
    private static final int PICK_FONT = 302;
    private static final int PICK_RECIPIENT = 303;

    private java.util.ArrayList<SubscriptionInfo> activeSims = new java.util.ArrayList<>();
    private static final int REQUEST_DEFAULT_SMS = 100;
    private static final int REQUEST_SMS_PERMISSIONS = 101;

    private boolean allowed(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 21) setTheme(isDarkMode()
                ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        buildScreen();
        handleComposeIntent(getIntent());
        requestDefaultSmsRole();
    }

    @Override public void onBackPressed() {
        if ("conversation_settings".equals(visibleScreen) && currentAddress != null) {
            showConversationScreen(currentAddress);
        } else if (!"messages".equals(visibleScreen)) {
            showHomeScreen();
        } else {
            super.onBackPressed();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleComposeIntent(intent);
    }

    private String currentAddress = null;
    private LinearLayout page;
    private LinearLayout conversationList;
    private boolean composingNew = false;
    private String activeFilter = "All";
    private LinearLayout filterTabs;
    private String pendingConversationWallpaper = null;
    private android.content.SharedPreferences conversationPrefs() { return getSharedPreferences("conversation_state", MODE_PRIVATE); }
    private java.util.Set<String> savedSet(String key) { return new java.util.HashSet<>(conversationPrefs().getStringSet(key, new java.util.HashSet<>())); }
    private void setConversationFlag(String key, String address, boolean enabled) { java.util.Set<String> values=savedSet(key); String normalized=normalizeConversationAddress(address); if(enabled) values.add(normalized); else values.remove(normalized); conversationPrefs().edit().putStringSet(key,values).apply(); }
    private boolean hasConversationFlag(String key, String address) { return savedSet(key).contains(normalizeConversationAddress(address)); }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView text(String value, float size) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(isDarkMode() ? 0xfff4f4f4 : 0xff202124);
        return v;
    }

    private void buildScreen() {
        showHomeScreen();
    }

    // Compact, fixed-size toolbar actions avoid Android Button's large default minimum width.
    private TextView toolbarIcon(String symbol, String description, int size) {
        TextView action = text(symbol, size);
        action.setGravity(android.view.Gravity.CENTER);
        action.setContentDescription(description);
        action.setClickable(true);
        action.setFocusable(true);
        action.setTextColor(isDarkMode() ? 0xfff0f5ff : 0xff344054);
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setColor(isDarkMode() ? 0xff233144 : 0xffe9eef8);
        background.setCornerRadius(dp(14));
        action.setBackground(background);
        return action;
    }

    private void basePage(String titleText, boolean showBack) {
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(12), dp(16), dp(12));
        // Keep the app's bottom navigation above Android's gesture/3-button bar.
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                top = bars.top;
                bottom = Math.max(bars.bottom, ime.bottom);
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            // Lift the whole composer above the keyboard while the message list
            // uses the remaining height and stays independently scrollable.
            view.setPadding(dp(16), dp(12) + top, dp(16), dp(12) + bottom);
            return insets;
        });
        page.setBackgroundColor(isDarkMode() ? 0xff101820 : 0xfff4f6fa);
        rootLayout = page;

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        if (showBack) {
            TextView back = toolbarIcon("‹", "Back to messages", 30);
            back.setOnClickListener(v -> showHomeScreen());
            toolbar.addView(back, new LinearLayout.LayoutParams(dp(42), dp(42)));
        }
        TextView title = text(titleText, 23);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, -2, 1);
        if (showBack) titleLp.leftMargin = dp(10);
        toolbar.addView(title, titleLp);
        if (!"Settings".equals(titleText)) {
            TextView settings = toolbarIcon("⚙", "Settings", 21);
            settings.setOnClickListener(v -> showSettings());
            toolbar.addView(settings, new LinearLayout.LayoutParams(dp(42), dp(42)));
        }
        page.addView(toolbar);
        status = text("", 12);
        page.addView(status);
        setContentView(page);
    }

    private void showHomeScreen() {
        ++contactsLoadVersion;
        ++chatLoadVersion;
        visibleScreen = "messages";
        currentAddress = null;
        messages = null;
        body = null;
        number = null;
        simSelector = null;
        simControlRow = null;
        messageScroll = null;
        composingNew = false;
        basePage("Messages", false);
        // basePage creates a generic toolbar; this screen has its own custom toolbar.
        // Remove the generic children so the title is not squeezed into a narrow column.
        page.removeAllViews();
        status = text("", 12);
        page.setPadding(dp(12), dp(8), dp(12), dp(4));
        // Keep the approved three-screen composition, with a dark home as requested.
        // The home is intentionally dark regardless of the global chat appearance option.
        android.graphics.drawable.GradientDrawable modernHomeBackground =
                new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    new int[]{0xff081611, 0xff10271d, 0xff0b1915});
        page.setBackgroundColor(0xff000000);
        status.setTextColor(0xffb5d0c1);
        boolean dark = true;
        int displaySize = conversationDisplaySize();
        int primary = 0xfff6f8ff;
        int secondary = 0xffa4c4b2;
        getWindow().setStatusBarColor(0xff000000);
        getWindow().setNavigationBarColor(0xff000000);
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController controller =
                    getWindow().getDecorView().getWindowInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(0,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        // Keep title and actions on one clean row, including on narrow phones.
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        toolbar.setMinimumHeight(dp(58));
        toolbar.setPadding(dp(2), dp(4), dp(2), dp(7));
        ImageView appIcon = new ImageView(this);
        appIcon.setImageResource(android.R.drawable.ic_dialog_email);
        appIcon.setColorFilter(0xffffffff);
        appIcon.setPadding(dp(10), dp(10), dp(10), dp(10));
        appIcon.setContentDescription("Simple Messages");
        android.graphics.drawable.GradientDrawable logo =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        new int[]{inboxAccent(0xff17b76d), inboxAccent(0xff087b4f)});
        logo.setCornerRadius(dp(14));
        appIcon.setBackground(logo);
        appIcon.setElevation(dp(3));
        LinearLayout.LayoutParams appIconLp =
                new LinearLayout.LayoutParams(dp(44), dp(44));
        appIconLp.rightMargin = dp(11);
        toolbar.addView(appIcon, appIconLp);
        TextView heading = text("Messages",
                displaySize == 0 ? 25 : displaySize == 1 ? 27 : 29);
        heading.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        heading.setTextColor(primary);
        heading.setLetterSpacing(-0.025f);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        ImageView searchAction = new ImageView(this);
        searchAction.setImageResource(android.R.drawable.ic_menu_search);
        searchAction.setColorFilter(inboxAccent(0xffb9e8cb));
        searchAction.setContentDescription("Search conversations");
        searchAction.setPadding(dp(9), dp(9), dp(9), dp(9));
        searchAction.setOnClickListener(v -> {
            if (search == null) return;
            search.requestFocus();
            android.view.inputmethod.InputMethodManager keyboard =
                    (android.view.inputmethod.InputMethodManager)
                            getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(search,
                    android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
        toolbar.addView(searchAction, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView settingsButton = toolbarIcon("⋮", "More options", 26);
        settingsButton.setTextColor(inboxAccent(0xffc5e8d3));
        android.graphics.drawable.GradientDrawable settingsBackground = new android.graphics.drawable.GradientDrawable();
        settingsBackground.setColor(inboxAccent(0xff173b2c));
        settingsBackground.setCornerRadius(dp(15));
        settingsButton.setBackground(settingsBackground);
        settingsButton.setOnClickListener(v -> showSettings());
        toolbar.addView(settingsButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        page.addView(toolbar);
        page.addView(status);

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Search conversations");
        search.setTextSize(displaySize == 0 ? 15 : displaySize == 1 ? 17 : 19);
        search.setTextColor(dark ? 0xfff6f9ff : 0xff202a36);
        search.setHintTextColor(inboxAccent(0xffb1d6c2));
        search.setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0);
        search.setCompoundDrawablePadding(dp(10));
        search.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(inboxAccent(0xffb1dec5)));
        search.setPadding(dp(14), dp(12), dp(14), dp(12));
        android.graphics.drawable.GradientDrawable searchBg = new android.graphics.drawable.GradientDrawable();
        searchBg.setCornerRadius(dp(26));
        searchBg.setColor(inboxAccent(0xff165038));
        searchBg.setStroke(dp(1), inboxAccent(0xff2b7856));
        search.setBackground(searchBg);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(-1, -2);
        searchLp.topMargin = dp(7);
        searchLp.bottomMargin = dp(7);
        page.addView(search, searchLp);
        search.setVisibility(View.VISIBLE);

        filterTabs = new LinearLayout(this);
        filterTabs.setGravity(android.view.Gravity.CENTER_VERTICAL);
        filterTabs.setPadding(0, dp(6), 0, dp(10));
        String[] filters = {"All", "Personal", "Groups", "Archived"};
        for (String filter : filters) {
            TextView tab = text(filter, displaySize == 0 ? 12 : displaySize == 1 ? 14 : 16);
            tab.setGravity(android.view.Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tab.setPadding(dp(3), dp(6), dp(3), dp(6));
            tab.setOnClickListener(v -> { activeFilter = filter; updateFilterTabStyles(); loadMessages(); });
            LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0,
                    dp(displaySize == 0 ? 38 : displaySize == 1 ? 43 : 48), 1);
            tabLp.leftMargin = dp(3);
            tabLp.rightMargin = dp(3);
            filterTabs.addView(tab, tabLp);
        }
        page.addView(filterTabs);
        updateFilterTabStyles();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        conversationList = new LinearLayout(this);
        conversationList.setOrientation(LinearLayout.VERTICAL);
        // Content can scroll behind the floating pencil, but enough bottom padding
        // remains to reveal the final conversation when scrolled to the end.
        conversationList.setPadding(dp(0), dp(2), dp(0), dp(90));
        scroll.addView(conversationList);
        FrameLayout homeContent = new FrameLayout(this);
        homeContent.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        TextView floatingCompose = toolbarIcon("✎", "Compose new message",
                displaySize == 0 ? 30 : displaySize == 1 ? 32 : 35);
        floatingCompose.setTextColor(0xffffffff);
        android.graphics.drawable.GradientDrawable fabBackground = new android.graphics.drawable.GradientDrawable();
        fabBackground.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        fabBackground.setColor(inboxAccent(0xff15bf70));
        floatingCompose.setBackground(fabBackground);
        floatingCompose.setElevation(dp(7));
        floatingCompose.setOnClickListener(v -> showConversationScreen(null));
        int composeSize = displaySize == 0 ? 58 : displaySize == 1 ? 64 : 70;
        FrameLayout.LayoutParams fab = new FrameLayout.LayoutParams(dp(composeSize), dp(composeSize),
                android.view.Gravity.END | android.view.Gravity.BOTTOM);
        fab.rightMargin = dp(12);
        fab.bottomMargin = dp(7);
        homeContent.addView(floatingCompose, fab);
        page.addView(homeContent, new LinearLayout.LayoutParams(-1, 0, 1));

        appendBottomNavigation("Messages");

        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int count, int after) {}
            public void onTextChanged(CharSequence s, int st, int before, int count) { filterConversationRows(s.toString()); }
            public void afterTextChanged(android.text.Editable e) {}
        });
        loadMessages();
    }

    private void updateFilterTabStyles() {
        if (filterTabs == null) return;
        boolean dark = isDarkMode();
        for (int i=0;i<filterTabs.getChildCount();i++) {
            TextView tab=(TextView)filterTabs.getChildAt(i);
            boolean selected=tab.getText().toString().equals(activeFilter);
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(18));
            if (selected && "messages".equals(visibleScreen)) {
                bg.setColors(new int[]{inboxAccent(0xff169d63), inboxAccent(0xff0a784b)});
                bg.setOrientation(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT);
                tab.setElevation(dp(3));
            } else {
                bg.setColor("messages".equals(visibleScreen) ? inboxAccent(0xff192e24) :
                        (dark ? 0xff202b38 : 0xffe9edf4));
                if ("messages".equals(visibleScreen)) bg.setStroke(dp(1), inboxAccent(0xff325641));
                tab.setElevation(0);
            }
            tab.setBackground(bg);
            tab.setTextColor(selected ? 0xffffffff :
                    ("messages".equals(visibleScreen) ? inboxAccent(0xffb9d1c3) :
                    (dark ? 0xffd7e0eb : 0xff475467)));
        }
    }

    private void appendBottomNavigation(String current) {
        boolean dark = isDarkMode();
        View separator = new View(this);
        separator.setBackgroundColor("Messages".equals(current) ? inboxAccent(0xff244233) : (dark ? 0xff2a3b50 : 0xffe1e7ef));
        LinearLayout.LayoutParams divider = new LinearLayout.LayoutParams(-1, dp(1));
        divider.topMargin = dp(6);
        page.addView(separator, divider);
        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bottom.setPadding(0, dp(7), 0, dp(3));
        bottom.setBackgroundColor(0xff000000);
        addBottomTab(bottom, "Messages", "▤", () -> showHomeScreen(), "Messages".equals(current));
        addBottomTab(bottom, "Contacts", "♙", () -> showContactsScreen(), "Contacts".equals(current));
        addBottomTab(bottom, "Settings", "⚙", () -> showSettings(), "Settings".equals(current));
        int displaySize = conversationDisplaySize();
        page.addView(bottom, new LinearLayout.LayoutParams(-1,
                dp(displaySize == 0 ? 64 : displaySize == 1 ? 72 : 80)));
    }

    private void addBottomTab(LinearLayout parent,String label,String symbol,Runnable action,boolean selected) {
        LinearLayout item=new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(android.view.Gravity.CENTER);
        int displaySize = conversationDisplaySize();
        ImageView icon = new ImageView(this);
        int iconRes = "Contacts".equals(label) ? android.R.drawable.ic_menu_myplaces :
                "Settings".equals(label) ? android.R.drawable.ic_menu_manage :
                android.R.drawable.ic_dialog_email;
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding(dp(3), dp(3), dp(3), dp(3));
        TextView name=text(label, displaySize == 0 ? 11 : displaySize == 1 ? 13 : 15);
        name.setGravity(android.view.Gravity.CENTER);
        int color = selected ? inboxAccent(0xff35d78e) :
                ("messages".equals(visibleScreen) ? inboxAccent(0xffb8cdbc) :
                0xffaeb9c7);
        icon.setColorFilter(color);
        name.setTextColor(color);
        name.setTypeface(android.graphics.Typeface.DEFAULT,
                selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        item.addView(icon, new LinearLayout.LayoutParams(-1,
                dp(displaySize == 0 ? 28 : displaySize == 1 ? 31 : 35)));
        item.addView(name);
        item.setContentDescription(label);
        if (selected && "messages".equals(visibleScreen)) {
            android.graphics.drawable.GradientDrawable navHighlight =
                    new android.graphics.drawable.GradientDrawable();
            navHighlight.setCornerRadius(dp(16));
            navHighlight.setColors(new int[]{inboxAccent(0xff114931), inboxAccent(0xff17392b)});
            navHighlight.setOrientation(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT);
            navHighlight.setStroke(dp(1), inboxAccent(0xff2b7552));
            item.setBackground(navHighlight);
        }
        item.setOnClickListener(v->action.run());
        parent.addView(item,new LinearLayout.LayoutParams(0,
                dp(displaySize == 0 ? 54 : displaySize == 1 ? 62 : 70),1));
    }

    private String contactDisplayName(String phone) {
        if (phone == null) return "";
        String saved = contactNames.get(phone);
        return saved == null || saved.trim().isEmpty() ? phone : saved;
    }

    private String queryContactName(String phone) {
        if (phone == null || !allowed(Manifest.permission.READ_CONTACTS)) return phone;
        try (Cursor cursor = getContentResolver().query(
                android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI
                        .buildUpon().appendPath(Uri.encode(phone)).build(),
                new String[]{android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name;
            }
        } catch (Exception ignored) { }
        return phone;
    }

    private android.graphics.Bitmap contactPhoto(String phone) {
        if(phone==null||!allowed(Manifest.permission.READ_CONTACTS))return null;
        try(Cursor cursor=getContentResolver().query(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI.buildUpon().appendPath(Uri.encode(phone)).build(),
                new String[]{android.provider.ContactsContract.PhoneLookup._ID},null,null,null)) {
            if(cursor!=null&&cursor.moveToFirst()){
                Uri uri=android.content.ContentUris.withAppendedId(android.provider.ContactsContract.Contacts.CONTENT_URI,cursor.getLong(0));
                try(java.io.InputStream stream=android.provider.ContactsContract.Contacts.openContactPhotoInputStream(getContentResolver(),uri,true)){
                    if(stream!=null) {
                        android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                        options.inSampleSize = 2;
                        android.graphics.Bitmap decoded = android.graphics.BitmapFactory.decodeStream(stream, null, options);
                        if (decoded != null) {
                            int bound = dp(96);
                            if (decoded.getWidth() > bound || decoded.getHeight() > bound) {
                                float scale = Math.min(bound / (float) decoded.getWidth(), bound / (float) decoded.getHeight());
                                android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(decoded,
                                        Math.max(1, Math.round(decoded.getWidth()*scale)),
                                        Math.max(1, Math.round(decoded.getHeight()*scale)), true);
                                if (decoded != small) decoded.recycle();
                                return small;
                            }
                        }
                        return decoded;
                    }
                }
            }
        }catch(Exception ignored){}
        return null;
    }
    private void styleContactAvatar(TextView avatar, String phone) {
        String name = contactDisplayName(phone);
        String initial = (name.isEmpty() || !Character.isLetter(name.charAt(0)))
                ? "✉" : name.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
        avatar.setText(initial);
        boolean darkAvatar = "messages".equals(visibleScreen)
                || "chat".equals(visibleScreen) || isDarkMode();
        avatar.setTextColor(darkAvatar ? 0xffffffff : 0xff315ee9);
        android.graphics.drawable.GradientDrawable placeholder =
                new android.graphics.drawable.GradientDrawable();
        placeholder.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        if (darkAvatar) {
            // Contact photos win when present; otherwise use a distinctive, stable gradient
            // so every contact isn't represented by the same blue circle.
            int idx = Math.floorMod((phone == null ? name : phone).hashCode(), 5);
            int[][] palette = {
                    {0xff4268ef, 0xff713fd4},
                    {0xff078aa6, 0xff1459b7},
                    {0xffb2488f, 0xff7346bc},
                    {0xffb16b2d, 0xffaf3e65},
                    {0xff167c73, 0xff2969bf}
            };
            placeholder.setColors(palette[idx]);
            placeholder.setOrientation(android.graphics.drawable.GradientDrawable.Orientation.TL_BR);
            placeholder.setStroke(dp(2), 0x5549a3d6);
        } else {
            placeholder.setColor(0xffe4eaff);
        }
        avatar.setBackground(placeholder);
        if (phone != null) {
            android.graphics.Bitmap cached = contactPictures.get(phone);
            if (cached != null && !cached.isRecycled()) applyAvatarPhoto(avatar, cached);
        }
    }

    private void applyAvatarPhoto(TextView avatar, android.graphics.Bitmap photo) {
        android.graphics.drawable.Drawable circle = new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(android.graphics.Canvas canvas) {
                android.graphics.Rect b = getBounds();
                if (b.width() <= 0 || b.height() <= 0 || photo.isRecycled()) return;
                android.graphics.BitmapShader shader = new android.graphics.BitmapShader(photo,
                        android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
                float scale = Math.max(b.width() / (float) photo.getWidth(), b.height() / (float) photo.getHeight());
                android.graphics.Matrix matrix = new android.graphics.Matrix();
                matrix.setScale(scale, scale);
                matrix.postTranslate(b.left + (b.width() - photo.getWidth() * scale) / 2f,
                        b.top + (b.height() - photo.getHeight() * scale) / 2f);
                shader.setLocalMatrix(matrix);
                p.setShader(shader);
                canvas.drawCircle(b.exactCenterX(), b.exactCenterY(),
                        Math.min(b.width(), b.height()) / 2f, p);
                p.setShader(null);
            }
            @Override public void setAlpha(int alpha) { p.setAlpha(alpha); invalidateSelf(); }
            @Override public void setColorFilter(android.graphics.ColorFilter filter) { p.setColorFilter(filter); invalidateSelf(); }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
        avatar.setText("");
        avatar.setBackground(circle);
    }

    private void bindContactPresentation(String phone, TextView avatar, TextView label) {
        if (phone == null || phone.isEmpty() || !allowed(Manifest.permission.READ_CONTACTS)) return;
        String known = contactNames.get(phone);
        if (known != null && label != null) label.setText(known);
        android.graphics.Bitmap cached = contactPictures.get(phone);
        if (cached != null) {
            applyAvatarPhoto(avatar, cached);
            if (known != null) return;
        }
        contactWorker.execute(() -> {
            String resolved = queryContactName(phone);
            if (resolved != null) contactNames.put(phone, resolved);
            android.graphics.Bitmap photo = cached != null ? cached : contactPhoto(phone);
            if (photo != null) contactPictures.put(phone, photo);
            runOnUiThread(() -> {
                if (avatar.getParent() == null) return;
                if (label != null && resolved != null) label.setText(resolved);
                if (photo != null && !photo.isRecycled()) applyAvatarPhoto(avatar, photo);
                else if (resolved != null) styleContactAvatar(avatar, phone);
            });
        });
    }

    private void showContactsScreen() {
        ++homeLoadVersion;
        ++chatLoadVersion;
        visibleScreen = "contacts";
        currentAddress = null;
        simSelector = null;
        simControlRow = null;
        body = null;
        messageScroll = null;
        basePage("Contacts", true);
        TextView hint=text("Choose a contact to start a conversation",13);
        hint.setPadding(0,dp(6),0,dp(12)); page.addView(hint);
        EditText filter=new EditText(this); filter.setSingleLine(true); filter.setHint("Search contacts"); page.addView(filter);
        ScrollView scroll=new ScrollView(this);
        LinearLayout list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); scroll.addView(list);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        appendBottomNavigation("Contacts");
        if(!allowed(Manifest.permission.READ_CONTACTS)) {
            TextView prompt=text("Allow Contacts access to show names and phone numbers.",14);
            prompt.setPadding(0,dp(20),0,dp(20)); page.addView(prompt);
            Button allow=new Button(this); allow.setText("Allow Contacts");
            allow.setOnClickListener(v->requestPermissions(new String[]{Manifest.permission.READ_CONTACTS},103));
            page.addView(allow); return;
        }
        final int loadId = ++contactsLoadVersion;
        TextView loading = text("Loading contacts…", 14);
        list.addView(loading);
        dataWorker.execute(() -> {
            java.util.ArrayList<String[]> contacts = new java.util.ArrayList<>();
            try (Cursor cursor = getContentResolver().query(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null,
                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
                if (cursor != null) while (cursor.moveToNext() && contacts.size() < 600) {
                    String name = cursor.getString(0), phone = cursor.getString(1);
                    if (name != null && phone != null) {
                        contacts.add(new String[]{name, phone});
                        contactNames.put(phone, name);
                    }
                }
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (loadId == contactsLoadVersion && "contacts".equals(visibleScreen))
                        loading.setText("Unable to read contacts: " + error.getMessage());
                });
                return;
            }
            runOnUiThread(() -> {
                if (loadId != contactsLoadVersion || !"contacts".equals(visibleScreen)) return;
                list.removeAllViews();
                if (contacts.isEmpty()) list.addView(text("No contacts with phone numbers.", 14));
                else renderContactsBatch(list, filter, contacts, 0, loadId);
            });
        });
        filter.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int count, int after) {}
            public void onTextChanged(CharSequence s, int st, int before, int count) {
                String q = s.toString().toLowerCase(java.util.Locale.ROOT);
                for (int i=0;i<list.getChildCount();i++) {
                    View v = list.getChildAt(i);
                    Object tag = v.getTag();
                    if (tag != null) v.setVisibility(tag.toString().contains(q) ? View.VISIBLE : View.GONE);
                }
            }
            public void afterTextChanged(android.text.Editable e) {}
        });
    }

    private void renderContactsBatch(LinearLayout list, EditText filter,
            java.util.ArrayList<String[]> contacts, int start, int loadId) {
        if (loadId != contactsLoadVersion || !"contacts".equals(visibleScreen)) return;
        int end = Math.min(start + 12, contacts.size());
        String q = filter.getText().toString().toLowerCase(java.util.Locale.ROOT);
        for (int i=start;i<end;i++) {
            String[] contact = contacts.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(10), dp(4), dp(10));
            TextView avatar = text("", 18);
            avatar.setGravity(android.view.Gravity.CENTER);
            styleContactAvatar(avatar, contact[1]);
            row.addView(avatar, new LinearLayout.LayoutParams(dp(42), dp(42)));
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setPadding(dp(12), 0, 0, 0);
            info.addView(text(contact[0], 15));
            info.addView(text(contact[1], 12));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            row.setTag((contact[0] + " " + contact[1]).toLowerCase(java.util.Locale.ROOT));
            row.setVisibility(row.getTag().toString().contains(q) ? View.VISIBLE : View.GONE);
            row.setOnClickListener(v -> showConversationScreen(contact[1]));
            list.addView(row);
            row.post(() -> bindContactPresentation(contact[1], avatar, null));
            View divider = new View(this);
            divider.setBackgroundColor(isDarkMode() ? 0xff303b48 : 0xffe6e9ef);
            list.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        if (end < contacts.size()) list.post(() -> renderContactsBatch(list, filter, contacts, end, loadId));
    }

    private void filterConversationRows(String query) {
        if (conversationList == null) return;
        String q = query == null ? "" : query.toLowerCase();
        for (int i = 0; i < conversationList.getChildCount(); i++) {
            View row = conversationList.getChildAt(i);
            Object tag = row.getTag();
            row.setVisibility(tag != null && tag.toString().toLowerCase().contains(q) ? View.VISIBLE : View.GONE);
        }
    }

    private void showConversationScreen(String address) {
        ++homeLoadVersion;
        ++contactsLoadVersion;
        visibleScreen = "chat";
        currentAddress = address;
        composingNew = address == null;
        basePage(address == null ? "New message" : address, true);
        page.setBackgroundColor(0xff000000);
        getWindow().setStatusBarColor(0xff000000);
        getWindow().setNavigationBarColor(0xff000000);
        status.setTextColor(0xffc2d1de);
        page.setPadding(dp(10), dp(10), dp(10), dp(9));

        // Dark conversation header from approved three-screen design.
        page.removeViewAt(0); // generic toolbar
        LinearLayout chatHeader = new LinearLayout(this);
        chatHeader.setGravity(android.view.Gravity.CENTER_VERTICAL);
        chatHeader.setPadding(dp(2), dp(4), dp(2), dp(12));
        chatHeader.setBackgroundColor(0xff000000);

        TextView back = text("‹", 32);
        back.setGravity(android.view.Gravity.CENTER);
        back.setTextColor(0xffffffff);
        back.setOnClickListener(v -> showHomeScreen());
        chatHeader.addView(back, new LinearLayout.LayoutParams(dp(38), dp(44)));

        TextView avatar = text("",17);
        avatar.setGravity(android.view.Gravity.CENTER);
        styleContactAvatar(avatar,address);
        LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        avatarLp.leftMargin = dp(6);
        chatHeader.addView(avatar, avatarLp);

        LinearLayout contactBlock = new LinearLayout(this);
        contactBlock.setOrientation(LinearLayout.VERTICAL);
        contactBlock.setPadding(dp(10), 0, dp(4), 0);
        TextView contactTitle = text(address == null ? "New message" : contactDisplayName(address), 16);
        contactTitle.setSingleLine(true);
        contactTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        contactTitle.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        contactTitle.setTextColor(0xfff8fafc);
        if (address != null) chatHeader.post(() -> bindContactPresentation(address, avatar, contactTitle));
        TextView contactNumber = text(address == null ? "Choose recipient" : address, 11);
        contactNumber.setSingleLine(true);
        contactNumber.setEllipsize(android.text.TextUtils.TruncateAt.END);
        contactNumber.setTextColor(0xffaebdd0);
        contactBlock.addView(contactTitle);
        contactBlock.addView(contactNumber);
        chatHeader.addView(contactBlock, new LinearLayout.LayoutParams(0, -2, 1));

        TextView call = text(address == null ? "♙" : "☎", 21);
        call.setGravity(android.view.Gravity.CENTER);
        call.setTextColor(0xfff6f8fc);
        call.setContentDescription(address == null ? "Choose a contact" : "Call contact");
        call.setOnClickListener(v -> {
            if (currentAddress == null) {
                chooseRecipientContact();
            } else {
                try { startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + currentAddress))); }
                catch (Exception ignored) {
                    Toast.makeText(this, "Phone dialer unavailable",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
        chatHeader.addView(call, new LinearLayout.LayoutParams(dp(42), dp(44)));

        TextView more = text("⋮", 25);
        more.setGravity(android.view.Gravity.CENTER);
        more.setTextColor(0xfff6f8fc);
        more.setContentDescription("Conversation settings");
        more.setOnClickListener(v -> showConversationSettings());
        more.setVisibility(address == null ? View.GONE : View.VISIBLE);
        chatHeader.addView(more, new LinearLayout.LayoutParams(dp(36), dp(44)));
        page.addView(chatHeader, 0);

        if (address == null) {
            LinearLayout recipientCard = new LinearLayout(this);
            recipientCard.setGravity(android.view.Gravity.CENTER_VERTICAL);
            recipientCard.setPadding(dp(12), dp(5), dp(8), dp(5));
            android.graphics.drawable.GradientDrawable recipientBackground =
                    new android.graphics.drawable.GradientDrawable();
            recipientBackground.setColor(0xff263446);
            recipientBackground.setCornerRadius(dp(18));
            recipientBackground.setStroke(dp(1), 0xff40526a);
            recipientCard.setBackground(recipientBackground);

            TextView toLabel = text("To", 15);
            toLabel.setTextColor(0xff94bcff);
            toLabel.setTypeface(android.graphics.Typeface.DEFAULT,
                    android.graphics.Typeface.BOLD);
            recipientCard.addView(toLabel);
            number = new EditText(this);
            number.setHint("Phone number or choose contact");
            number.setSingleLine(true);
            number.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
            number.setTextSize(16);
            number.setTextColor(0xfff7faff);
            number.setHintTextColor(0xffa3b6c9);
            number.setPadding(dp(9), dp(9), dp(6), dp(9));
            number.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            LinearLayout.LayoutParams numberLp = new LinearLayout.LayoutParams(0, -2, 1);
            numberLp.leftMargin = dp(7);
            recipientCard.addView(number, numberLp);

            TextView pickContact = text("♙", 25);
            pickContact.setGravity(android.view.Gravity.CENTER);
            pickContact.setTextColor(0xffa5c9ff);
            pickContact.setContentDescription("Choose a contact");
            pickContact.setOnClickListener(v -> chooseRecipientContact());
            recipientCard.addView(pickContact,
                    new LinearLayout.LayoutParams(dp(40), dp(44)));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            cardLp.topMargin = dp(5);
            cardLp.bottomMargin = dp(7);
            page.addView(recipientCard, cardLp);
        } else {
            number = new EditText(this);
            number.setVisibility(View.GONE);
            number.setText(address);
            page.addView(number);
        }

        ScrollView chatScroll = new ScrollView(this);
        messageScroll = chatScroll;
        chatScroll.setFillViewport(true);
        chatScroll.setClipToPadding(false);
        chatScroll.setVerticalScrollBarEnabled(false);
        messages = new LinearLayout(this);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(dp(10), dp(14), dp(10), dp(14));
        if (address == null) {
            messages.setGravity(android.view.Gravity.CENTER);
            LinearLayout welcome = new LinearLayout(this);
            welcome.setOrientation(LinearLayout.VERTICAL);
            welcome.setGravity(android.view.Gravity.CENTER);
            welcome.setPadding(dp(22), dp(17), dp(22), dp(17));
            android.graphics.drawable.GradientDrawable welcomeBg =
                    new android.graphics.drawable.GradientDrawable();
            welcomeBg.setColor(0xb71c2c3d);
            welcomeBg.setCornerRadius(dp(22));
            welcome.setBackground(welcomeBg);
            TextView welcomeTitle = text("New conversation", 19);
            welcomeTitle.setTextColor(0xffffffff);
            welcomeTitle.setTypeface(android.graphics.Typeface.DEFAULT,
                    android.graphics.Typeface.BOLD);
            welcomeTitle.setGravity(android.view.Gravity.CENTER);
            welcome.addView(welcomeTitle);
            TextView welcomeDetail = text("Choose a recipient above to start chatting.", 14);
            welcomeDetail.setTextColor(0xffd8e4f1);
            welcomeDetail.setGravity(android.view.Gravity.CENTER);
            LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(-1, -2);
            detailLp.topMargin = dp(6);
            welcome.addView(welcomeDetail, detailLp);
            messages.addView(welcome, new LinearLayout.LayoutParams(-1, -2));
        }
        chatScroll.addView(messages, new ScrollView.LayoutParams(-1, -2));
        page.addView(chatScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout composerRow = new LinearLayout(this);
        composerRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        composerRow.setPadding(0, dp(8), 0, dp(5));

        TextView attach = toolbarIcon("+", "Add a picture", 27);
        attach.setTextColor(0xfff7f8fd);
        attach.setOnClickListener(v -> chooseMmsImage());
        composerRow.addView(attach, new LinearLayout.LayoutParams(dp(44), dp(44)));

        body = new EditText(this);
        body.setHint("Text message · SMS");
        body.setSingleLine(false);
        body.setMinLines(1);
        body.setMaxLines(8);
        body.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        body.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NONE);
        body.setTextColor(0xfff6f8fc);
        body.setHintTextColor(0xffaebbd0);
        body.setTextSize(16);
        body.setMinHeight(dp(46));
        body.setPadding(dp(14), dp(10), dp(14), dp(10));
        android.graphics.drawable.GradientDrawable inputBg = new android.graphics.drawable.GradientDrawable();
        inputBg.setCornerRadius(dp(24));
        inputBg.setColor(0xff29323b);
        inputBg.setStroke(dp(1), 0xff3b4656);
        body.setBackground(inputBg);
        body.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && messageScroll != null) {
                messageScroll.post(() -> messageScroll.fullScroll(View.FOCUS_DOWN));
            }
        });
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(0, -2, 1);
        inputLp.leftMargin = dp(8);
        composerRow.addView(body, inputLp);

        simControlRow = new LinearLayout(this);
        simControlRow.setGravity(android.view.Gravity.CENTER);
        simSelector = new Spinner(this, Spinner.MODE_DROPDOWN);
        simSelector.setBackgroundColor(0xff000000);
        simSelector.setPopupBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xff000000));
        simSelector.setDropDownWidth(dp(250));
        simSelector.setContentDescription("Choose SMS SIM");
        simControlRow.addView(simSelector, new LinearLayout.LayoutParams(dp(48), dp(48)));
        composerRow.addView(simControlRow, new LinearLayout.LayoutParams(dp(48), dp(48)));
        refreshSimChoices();
        TextView send = text("➤", 23);
        send.setTextColor(0xffffffff);
        send.setGravity(android.view.Gravity.CENTER);
        send.setContentDescription("Send message");
        android.graphics.drawable.GradientDrawable sendCircle = new android.graphics.drawable.GradientDrawable();
        sendCircle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        sendCircle.setColor(0xff2864e8);
        send.setBackground(sendCircle);
        send.setOnClickListener(v -> {
            if (pendingMmsImage != null) launchMmsComposer();
            else sendSms();
        });
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        sendLp.leftMargin = dp(8);
        composerRow.addView(send, sendLp);
        page.addView(composerRow);
        composerRow.setBackgroundColor(0xff000000);
        if (messageScroll != null) messageScroll.setBackground(null);
        applyAppearance();
        if (address == null) {
            messageScroll.setBackgroundColor(0xff000000);
        } else {
            applyConversationAppearance(address);
            loadConversation(address);
        }
    }

    private class MessageBubbleDrawable extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int color;
        private final boolean outgoing;
        MessageBubbleDrawable(int color, boolean outgoing) { this.color = color; this.outgoing = outgoing; }
        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float tail = dp(9), radius = dp(18);
            float left = b.left, top = b.top, right = b.right, bottom = b.bottom - tail;
            paint.setColor(color);
            android.graphics.RectF bodyRect = new android.graphics.RectF(left, top, right, bottom);
            canvas.drawRoundRect(bodyRect, radius, radius, paint);
            android.graphics.Path path = new android.graphics.Path();
            if (outgoing) {
                path.moveTo(right - dp(24), bottom - dp(1));
                path.quadTo(right - dp(12), bottom + dp(1), right - dp(3), b.bottom);
                path.quadTo(right - dp(5), bottom - dp(1), right - dp(13), bottom - dp(9));
            } else {
                path.moveTo(left + dp(24), bottom - dp(1));
                path.quadTo(left + dp(12), bottom + dp(1), left + dp(3), b.bottom);
                path.quadTo(left + dp(5), bottom - dp(1), left + dp(13), bottom - dp(9));
            }
            path.close();
            canvas.drawPath(path, paint);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        @Override public boolean getPadding(android.graphics.Rect padding) {
            padding.set(dp(1), dp(1), dp(1), dp(9)); return true;
        }
    }

    private void loadConversation(String address) {
        if (messages == null || !allowed(Manifest.permission.READ_SMS)) return;
        final int loadId = ++chatLoadVersion;
        final LinearLayout target = messages;
        target.removeAllViews();
        TextView loading = text("Loading conversation…", 13);
        target.addView(loading);
        dataWorker.execute(() -> {
            // The SMS database can be very large. Read it off the UI thread and keep only
            // the latest 180 matching messages; render a few bubbles at a time.
            java.util.ArrayList<String[]> found = new java.util.ArrayList<>();
            String normalized = normalizeConversationAddress(address);
            try (Cursor cursor = getContentResolver().query(Telephony.Sms.CONTENT_URI,
                    new String[]{"address","body","type","date"}, null, null, "date DESC")) {
                if (cursor != null) while (cursor.moveToNext() && found.size() < 180) {
                    String sender = cursor.getString(0);
                    if (!normalized.equals(normalizeConversationAddress(sender))) continue;
                    found.add(new String[]{sender, cursor.getString(1),
                            cursor.getString(2), cursor.getString(3)});
                }
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (loadId == chatLoadVersion && "chat".equals(visibleScreen) && target == messages)
                        loading.setText("Unable to load conversation: " + error.getMessage());
                });
                return;
            }
            java.util.Collections.reverse(found);
            runOnUiThread(() -> {
                if (loadId != chatLoadVersion || !"chat".equals(visibleScreen) || target != messages)
                    return;
                target.removeAllViews();
                if (found.isEmpty()) {
                    TextView empty = text("No messages yet. Send the first message below.", 14);
                    empty.setPadding(dp(12), dp(24), dp(12), dp(24));
                    target.addView(empty);
                } else renderConversationBatch(address, target, found, 0, loadId);
            });
        });
    }

    private void renderConversationBatch(String address, LinearLayout target,
            java.util.ArrayList<String[]> items, int start, int loadId) {
        if (loadId != chatLoadVersion || !"chat".equals(visibleScreen) || target != messages) return;
        int outgoing = appearance().getInt(conversationKey("outgoing", address),
                appearance().getInt("bubble_outgoing", 0xff2864e8));
        int incoming = appearance().getInt(conversationKey("incoming", address),
                appearance().getInt("bubble_incoming", 0xff252525));
        String chatFont = appearance().getString(conversationKey("font", address), "Use global font");
        String effectiveFont = "Use global font".equals(chatFont)
                ? appearance().getString("font", "System default") : chatFont;
        android.graphics.Typeface messageFace = selectedMessageTypeface();
        if ("System default".equals(effectiveFont)) messageFace = android.graphics.Typeface.DEFAULT;
        else if ("Modern".equals(effectiveFont)) messageFace = android.graphics.Typeface.create("sans-serif-light", 0);
        else if ("Classic".equals(effectiveFont)) messageFace = android.graphics.Typeface.SERIF;
        else if ("Rounded".equals(effectiveFont)) messageFace = android.graphics.Typeface.create("sans-serif-rounded", 0);
        else if ("Handwritten".equals(effectiveFont)) messageFace = android.graphics.Typeface.create("casual", 0);
        else if ("Monospace".equals(effectiveFont)) messageFace = android.graphics.Typeface.MONOSPACE;
        int chatSize = appearance().getInt(conversationKey("font_size", address),
                appearance().getInt("font_size", 16));
        boolean bold = appearance().getBoolean(conversationKey("bold", address),
                appearance().getBoolean("bold", false));
        java.text.SimpleDateFormat fmt =
                new java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault());
        int end = Math.min(start + 12, items.size());
        if (start == 0 && !items.isEmpty()) {
            long firstStamp = 0L;
            try { firstStamp = Long.parseLong(items.get(0)[3]); } catch (Exception ignored) {}
            java.text.SimpleDateFormat dayFmt =
                    new java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault());
            java.text.SimpleDateFormat cmp =
                    new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault());
            String day = firstStamp > 0 && cmp.format(new java.util.Date(firstStamp))
                    .equals(cmp.format(new java.util.Date()))
                    ? "Today" : dayFmt.format(new java.util.Date(firstStamp));
            TextView dateChip = text(day, 12);
            dateChip.setTextColor(0xffffffff);
            dateChip.setGravity(android.view.Gravity.CENTER);
            dateChip.setPadding(dp(15), dp(5), dp(15), dp(5));
            android.graphics.drawable.GradientDrawable pill =
                    new android.graphics.drawable.GradientDrawable();
            pill.setColor(0xc02c3342);
            pill.setCornerRadius(dp(20));
            dateChip.setBackground(pill);
            LinearLayout.LayoutParams dateLp = new LinearLayout.LayoutParams(-2, -2);
            dateLp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            dateLp.topMargin = dp(12);
            dateLp.bottomMargin = dp(16);
            target.addView(dateChip, dateLp);
        }
        for (int i=start;i<end;i++) {
            String[] item = items.get(i);
            boolean sent = String.valueOf(Telephony.Sms.MESSAGE_TYPE_SENT).equals(item[2]);
            String content = item[1] == null ? "" : item[1];
            long timestamp = 0;
            try { timestamp = Long.parseLong(item[3]); } catch (Exception ignored) {}
            LinearLayout line = new LinearLayout(this);
            line.setGravity(sent ? android.view.Gravity.END : android.view.Gravity.START);
            line.setPadding(dp(2), dp(4), dp(2), dp(4));
            LinearLayout bubble = new LinearLayout(this);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setBackground(new MessageBubbleDrawable(sent ? outgoing : incoming, sent));
            bubble.setPadding(dp(16), dp(12), dp(16), dp(18));
            TextView messageText = text(content, chatSize);
            messageText.setTextColor(0xfff5f7fa);
            messageText.setTypeface(messageFace,
                    bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            // Link detection is deferred to avoid expensive link scanning on every message.
            messageText.setAutoLinkMask(0);
            int maxWidth = (int)(getResources().getDisplayMetrics().widthPixels * 0.78f);
            messageText.setMaxWidth(Math.min(maxWidth, dp(320)) - dp(32));
            messageText.setIncludeFontPadding(true);
            messageText.setLineSpacing(dp(2), 1f);
            bubble.addView(messageText);
            String receiptKey = "receipt_" + normalizeConversationAddress(item[0])
                    + "_" + Integer.toHexString(content.hashCode());
            int receiptState = appearance().getInt(receiptKey, 0);
            String ticks = !sent ? "" : (receiptState >= 2 ? "  ✓✓" :
                    receiptState == 1 ? "  ✓" : "  ◷");
            TextView time = text((sent ? "You · " : "") +
                    fmt.format(new java.util.Date(timestamp)) + ticks, 10);
            time.setTextColor(sent && receiptState >= 2 ? 0xff7dd3fc :
                    sent ? 0xffe6efff : 0xffc6d0d9);
            time.setGravity(android.view.Gravity.END);
            LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(-1, -2);
            timeLp.topMargin = dp(5);
            bubble.addView(time, timeLp);
            line.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
            target.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
        if (end < items.size()) {
            target.post(() -> renderConversationBatch(address, target, items, end, loadId));
        } else if (messageScroll != null) {
            messageScroll.post(() -> {
                if (loadId == chatLoadVersion && messageScroll != null)
                    messageScroll.fullScroll(View.FOCUS_DOWN);
            });
        }
    }

    private android.content.SharedPreferences simPrefs() { return getSharedPreferences("sim_customization", MODE_PRIVATE); }
    private String simPrefKey(String kind, int slot) { return kind + "_" + slot; }
    private String simDisplayName(SubscriptionInfo info) {
        int slot = info == null ? 0 : Math.max(0, info.getSimSlotIndex());
        String custom = simPrefs().getString(simPrefKey("name", slot), "");
        if (!custom.trim().isEmpty()) return custom;
        if (info != null && info.getDisplayName() != null) return info.getDisplayName().toString();
        return "SIM " + (slot + 1);
    }
    private int simAccentColor(int slot) {
        int fallback = slot == 1 ? 0xff16a34a : 0xff2864e8;
        return simPrefs().getInt(simPrefKey("color", slot), fallback);
    }
    private String lastFourForSim(SubscriptionInfo info) {
        if (info == null) return "••••";
        int slot = Math.max(0, info.getSimSlotIndex());
        if (!simPrefs().getBoolean("show_last_four", true)) return "";
        String manual = simPrefs().getString(simPrefKey("manual_number", slot), "");
        if (manual.trim().length() >= 4) {
            String digits = manual.replaceAll("[^0-9]", "");
            if (digits.length() >= 4) return "••" + digits.substring(digits.length() - 4);
        }
        if (!allowed(Manifest.permission.READ_PHONE_NUMBERS)) return "••••";
        try {
            String phone = info.getNumber();
            if (Build.VERSION.SDK_INT >= 33) {
                SubscriptionManager manager = getSystemService(SubscriptionManager.class);
                if (manager != null) {
                    String current = manager.getPhoneNumber(info.getSubscriptionId());
                    if (current != null && !current.trim().isEmpty()) phone = current;
                }
            }
            if (phone == null) return "••••";
            String digits = phone.replaceAll("[^0-9]", "");
            return digits.length() >= 4 ? "••" + digits.substring(digits.length() - 4) : "••••";
        } catch (Exception ignored) {
            return "••••";
        }
    }

    private boolean isMobileDataSim(SubscriptionInfo info) {
        if (info == null || Build.VERSION.SDK_INT < 24) return false;
        try {
            return info.getSubscriptionId() == SubscriptionManager.getDefaultDataSubscriptionId();
        } catch (Exception ignored) {
            return false;
        }
    }

    private void refreshSimChoices() {
        if (simSelector == null) return;
        if (Build.VERSION.SDK_INT < 22) return;
        if (!allowed(Manifest.permission.READ_PHONE_STATE)) {
            simSelector.setAdapter(new ArrayAdapter<>(this,
                    android.R.layout.simple_spinner_dropdown_item,
                    new String[] {"Allow phone permission"}));
            if (simControlRow != null) simControlRow.setVisibility(View.VISIBLE);
            simSelector.setVisibility(View.VISIBLE);
            simSelector.setOnTouchListener((v,event) -> { if (event.getAction() == android.view.MotionEvent.ACTION_UP) requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, 104); return true; });
            return;
        }
        simSelector.setOnTouchListener(null);
        try {
            SubscriptionManager manager = getSystemService(SubscriptionManager.class);
            activeSims = new java.util.ArrayList<>();
            if (manager != null) {
                java.util.List<SubscriptionInfo> listed = manager.getActiveSubscriptionInfoList();
                if (listed != null) activeSims.addAll(listed);
            }
            BaseAdapter adapter = new BaseAdapter() {
                public int getCount() { return Math.max(1, activeSims.size()); }
                public Object getItem(int position) { return activeSims.isEmpty() ? null : activeSims.get(position); }
                public long getItemId(int position) {
                    SubscriptionInfo item = activeSims.isEmpty() ? null : activeSims.get(position);
                    return item == null ? -1 : item.getSubscriptionId();
                }
                public View getView(int position, View recycled, android.view.ViewGroup parent) {
                    SubscriptionInfo item = activeSims.isEmpty() ? null : activeSims.get(position);
                    int slot = item == null ? 0 : Math.max(0, item.getSimSlotIndex());
                    final int accent = simAccentColor(slot);
                    final boolean data = item != null && item.getSubscriptionId() == SubscriptionManager.getDefaultDataSubscriptionId();
                    View selected = new View(MainActivity.this) {
                        final android.graphics.Paint p = new android.graphics.Paint(3);
                        @Override protected void onDraw(android.graphics.Canvas c) {
                            super.onDraw(c);
                            float x = getWidth()/2f, y = getHeight()/2f - dp(6);
                            android.graphics.Path shape = new android.graphics.Path();
                            shape.moveTo(x-dp(13), y-dp(17)); shape.lineTo(x+dp(5), y-dp(17));
                            shape.lineTo(x+dp(13), y-dp(9)); shape.lineTo(x+dp(13), y+dp(17));
                            shape.lineTo(x-dp(13), y+dp(17)); shape.close();
                            p.setColor(accent); p.setStyle(android.graphics.Paint.Style.FILL); c.drawPath(shape,p);
                            p.setStyle(android.graphics.Paint.Style.FILL); p.setTextAlign(android.graphics.Paint.Align.CENTER);
                            p.setColor(0xffffffff); p.setTextSize(dp(15)); c.drawText(item == null ? "?" : String.valueOf(slot+1),x,y+dp(5),p);
                            if (item != null) { String last = lastFourForSim(item).replace("•", ""); if (last.isEmpty() && simPrefs().getBoolean("show_last_four", true)) last = "••••"; p.setColor(0xffffffff); p.setTextSize(dp(9)); c.drawText(last,x,getHeight()-dp(2),p); }
                            if(data){p.setColor(0xffffffff);p.setTextSize(dp(10));c.drawText("↕",x+dp(18),y-dp(10),p);}
                        }
                    };
                    selected.setLayoutParams(new android.view.ViewGroup.LayoutParams(dp(48), dp(48)));
                    selected.setContentDescription(item == null ? "No active SIM detected" : simDisplayName(item) + (data ? ", mobile data SIM" : ""));
                    return selected;
                }
                public View getDropDownView(int position, View recycled, android.view.ViewGroup parent) {
                    SubscriptionInfo item = activeSims.isEmpty() ? null : activeSims.get(position);
                    int slot = item == null ? 0 : Math.max(0, item.getSimSlotIndex());
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(14), dp(11), dp(14), dp(11));
                    row.setBackgroundColor(0xff000000);
                    TextView indicator = text("●", 19);
                    indicator.setTextColor(simAccentColor(slot));
                    row.addView(indicator, new LinearLayout.LayoutParams(dp(28), -2));
                    LinearLayout descriptions = new LinearLayout(MainActivity.this);
                    descriptions.setOrientation(LinearLayout.VERTICAL);
                    TextView title = text(item == null ? "Select SIM" :
                            simDisplayName(item), 15);
                    title.setTextColor(0xfff8faff);
                    title.setTypeface(android.graphics.Typeface.DEFAULT,
                            android.graphics.Typeface.BOLD);
                    descriptions.addView(title);
                    if (item != null) {
                        String secondary = "SIM " + (slot + 1) + (item.getSubscriptionId() == SubscriptionManager.getDefaultDataSubscriptionId() ? " · ↕ Mobile data" : "");
                        if (simPrefs().getBoolean("show_last_four", true))
                            secondary += " · " + lastFourForSim(item);
                        TextView detail = text(secondary, 12);
                        detail.setTextColor(0xffafc3d8);
                        descriptions.addView(detail);
                    }
                    row.addView(descriptions, new LinearLayout.LayoutParams(-1, -2));
                    return row;
                }
            };
            simSelector.setAdapter(adapter);
            simSelector.setVisibility(View.VISIBLE);
            if (simControlRow != null) simControlRow.setVisibility(View.VISIBLE);
            int savedSubId = getPreferences(MODE_PRIVATE).getInt("sms_sub_id", SmsManager.getDefaultSmsSubscriptionId());
            for (int i = 0; i < activeSims.size(); i++) {
                if (activeSims.get(i).getSubscriptionId() == savedSubId) {
                    simSelector.setSelection(i);
                    break;
                }
            }
        } catch (Exception error) {
            status.setText("Unable to list SIM cards: " + error.getMessage());
        }
    }

    private int selectedSmsSubscriptionId() {
        if (activeSims.size() > 0 && simSelector != null
                && simSelector.getSelectedItemPosition() >= 0
                && simSelector.getSelectedItemPosition() < activeSims.size()) {
            int subId = activeSims.get(simSelector.getSelectedItemPosition()).getSubscriptionId();
            getPreferences(MODE_PRIVATE).edit().putInt("sms_sub_id", subId).apply();
            return subId;
        }
        return SmsManager.getDefaultSmsSubscriptionId();
    }

    private void chooseRecipientContact() {
        Intent intent = new Intent(Intent.ACTION_PICK,
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
        try { startActivityForResult(intent, PICK_RECIPIENT); }
        catch (Exception error) {
            Toast.makeText(this, "Contact picker unavailable.", Toast.LENGTH_SHORT).show();
        }
    }

    private void chooseDocument(String mime, int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(mime);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(intent, request); }
        catch (Exception e) { Toast.makeText(this, "File picker unavailable", Toast.LENGTH_SHORT).show(); }
    }


    private android.graphics.Typeface selectedMessageTypeface() {
        String font = appearance().getString("font", "System default");
        if ("Modern".equals(font)) return android.graphics.Typeface.create("sans-serif-light", 0);
        if ("Classic".equals(font)) return android.graphics.Typeface.SERIF;
        if ("Rounded".equals(font)) return android.graphics.Typeface.create("sans-serif-rounded", 0);
        if ("Handwritten".equals(font)) return android.graphics.Typeface.create("casual", 0);
        if ("Monospace".equals(font)) return android.graphics.Typeface.MONOSPACE;
        if ("Custom".equals(font)) {
            try { return android.graphics.Typeface.createFromFile(new java.io.File(getFilesDir(), "custom_font.ttf")); }
            catch (Exception ignored) { }
        }
        return android.graphics.Typeface.DEFAULT;
    }

    private String conversationKey(String suffix, String address) {
        return "conversation_" + Integer.toHexString(normalizeConversationAddress(address).hashCode()) + "_" + suffix;
    }
    private java.io.File conversationWallpaperFile(String address) {
        return new java.io.File(getFilesDir(), "conversation_wallpaper_" + Integer.toHexString(normalizeConversationAddress(address).hashCode()));
    }
    private android.graphics.Bitmap renderConversationWallpaper(java.io.File photo, int brightness, int blur) {
        try {
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(photo.getAbsolutePath(), bounds);
            int sample = 1;
            while (bounds.outWidth / sample > 1000 || bounds.outHeight / sample > 1000) sample *= 2;
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            android.graphics.Bitmap source = android.graphics.BitmapFactory.decodeFile(photo.getAbsolutePath(), opts);
            if (source == null) return null;
            android.graphics.Bitmap result = source;
            if (blur > 0) {
                int divisor = 1 + blur;
                android.graphics.Bitmap small = android.graphics.Bitmap.createScaledBitmap(source,
                        Math.max(1, source.getWidth() / divisor), Math.max(1, source.getHeight() / divisor), true);
                result = android.graphics.Bitmap.createScaledBitmap(small, source.getWidth(), source.getHeight(), true);
                if (small != source && small != result) small.recycle();
                if (source != result) source.recycle();
            }
            if (brightness != 100) {
                android.graphics.Bitmap adjusted = result.copy(android.graphics.Bitmap.Config.ARGB_8888, true);
                int[] pixels = new int[adjusted.getWidth() * adjusted.getHeight()];
                adjusted.getPixels(pixels, 0, adjusted.getWidth(), 0, 0, adjusted.getWidth(), adjusted.getHeight());
                float factor = brightness / 100f;
                for (int i = 0; i < pixels.length; i++) {
                    int color = pixels[i];
                    pixels[i] = android.graphics.Color.argb(android.graphics.Color.alpha(color),
                            Math.min(255, Math.round(android.graphics.Color.red(color) * factor)),
                            Math.min(255, Math.round(android.graphics.Color.green(color) * factor)),
                            Math.min(255, Math.round(android.graphics.Color.blue(color) * factor)));
                }
                adjusted.setPixels(pixels, 0, adjusted.getWidth(), 0, 0, adjusted.getWidth(), adjusted.getHeight());
                if (result != source) result.recycle();
                result = adjusted;
            }
            return result;
        } catch (Exception ignored) { return null; }
    }

    private void applyConversationAppearance(String address) {
        if (address == null || messageScroll == null) return;
        int brightness = appearance().getInt(conversationKey("brightness", address), 88);
        int blur = appearance().getInt(conversationKey("blur", address), 0);
        java.io.File photo = conversationWallpaperFile(address);
        if (photo.exists()) {
            android.graphics.Bitmap bitmap = renderConversationWallpaper(photo, brightness, blur);
            if (bitmap != null) {
                android.graphics.drawable.BitmapDrawable bg =
                        new android.graphics.drawable.BitmapDrawable(getResources(), bitmap);
                bg.setGravity(android.view.Gravity.FILL);
                messageScroll.setBackground(bg);
                return;
            }
        }
        String builtIn = appearance().getString(conversationKey("builtin", address), "none");
        if ("none".equals(builtIn)) messageScroll.setBackgroundColor(0xff000000);
        else messageScroll.setBackground(new ScenicLakeDrawable(builtIn, brightness, blur));
    }

    private void showWallpaperPreview() {
        if (currentAddress == null) return;
        final String address = currentAddress;
        java.io.File photo = conversationWallpaperFile(address);
        if (!photo.exists()) {
            Toast.makeText(this, "Choose a conversation wallpaper first.", Toast.LENGTH_SHORT).show();
            return;
        }
        int savedBrightness = appearance().getInt(conversationKey("brightness", address), 100);
        int savedBlur = appearance().getInt(conversationKey("blur", address), 0);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(10), dp(14), dp(4));
        FrameLayout preview = new FrameLayout(this);
        preview.setBackgroundColor(0xff263746);
        LinearLayout sample = new LinearLayout(this);
        sample.setOrientation(LinearLayout.VERTICAL);
        sample.setPadding(dp(12), dp(14), dp(12), dp(14));
        TextView incoming = new TextView(this);
        incoming.setText("Hey! How's it going?");
        incoming.setTextColor(0xff202124);
        incoming.setPadding(dp(12), dp(9), dp(12), dp(9));
        android.graphics.drawable.GradientDrawable incomingBg = new android.graphics.drawable.GradientDrawable();
        incomingBg.setColor(0xfff2f4f7); incomingBg.setCornerRadius(dp(18));
        incoming.setBackground(incomingBg);
        TextView outgoing = new TextView(this);
        outgoing.setText("Looking good! 👍");
        outgoing.setTextColor(0xffffffff);
        outgoing.setPadding(dp(12), dp(9), dp(12), dp(9));
        android.graphics.drawable.GradientDrawable outgoingBg = new android.graphics.drawable.GradientDrawable();
        outgoingBg.setColor(0xff2864e8); outgoingBg.setCornerRadius(dp(18));
        outgoing.setBackground(outgoingBg);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(-2, -2);
        right.gravity = android.view.Gravity.RIGHT; right.topMargin = dp(10);
        sample.addView(incoming, new LinearLayout.LayoutParams(-2, -2));
        sample.addView(outgoing, right);
        preview.addView(sample);
        content.addView(preview, new LinearLayout.LayoutParams(-1, dp(190)));
        TextView brightnessLabel = new TextView(this);
        content.addView(brightnessLabel);
        SeekBar brightness = new SeekBar(this);
        brightness.setMax(150); brightness.setProgress(savedBrightness);
        content.addView(brightness);
        TextView blurLabel = new TextView(this);
        content.addView(blurLabel);
        SeekBar blur = new SeekBar(this);
        blur.setMax(10); blur.setProgress(savedBlur);
        content.addView(blur);
        Runnable refresh = () -> {
            int b = brightness.getProgress(), bl = blur.getProgress();
            brightnessLabel.setText("Brightness: " + b + "%");
            blurLabel.setText("Blur: " + bl);
            android.graphics.Bitmap bitmap = renderConversationWallpaper(photo, b, bl);
            if (bitmap != null) {
                android.graphics.drawable.BitmapDrawable bg = new android.graphics.drawable.BitmapDrawable(getResources(), bitmap);
                bg.setGravity(android.view.Gravity.FILL);
                preview.setBackground(bg);
            }
        };
        brightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int value, boolean fromUser) { refresh.run(); }
            public void onStartTrackingTouch(SeekBar seekBar) {}
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        blur.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int value, boolean fromUser) { refresh.run(); }
            public void onStartTrackingTouch(SeekBar seekBar) {}
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Wallpaper preview")
                .setView(content).setPositiveButton("Apply", (d, which) -> {
                    appearance().edit().putInt(conversationKey("brightness", address), brightness.getProgress())
                            .putInt(conversationKey("blur", address), blur.getProgress()).apply();
                    if (currentAddress != null && normalizeConversationAddress(currentAddress).equals(normalizeConversationAddress(address))) {
                        applyConversationAppearance(address);
                    }
                }).setNegativeButton("Cancel", null).create();
        dialog.show();
        refresh.run();
    }
    private void addConversationSettingRow(LinearLayout parent, String symbol,
            String label, String detail, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(13), dp(10), dp(13));
        TextView icon = text(symbol, 22);
        icon.setTextColor(0xffdfebff);
        icon.setGravity(android.view.Gravity.CENTER);
        row.addView(icon, new LinearLayout.LayoutParams(dp(35), dp(42)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(9), 0, dp(3), 0);
        TextView title = text(label, 15);
        title.setTextColor(0xfff6f8ff);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        labels.addView(title);
        if (detail != null && !detail.isEmpty()) {
            TextView summary = text(detail, 12);
            summary.setTextColor(0xffa9bacd);
            labels.addView(summary);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = text("›", 25);
        arrow.setTextColor(0xff94baff);
        arrow.setGravity(android.view.Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(24), -2));
        android.graphics.drawable.GradientDrawable card =
                new android.graphics.drawable.GradientDrawable();
        card.setColor(0xff253140);
        card.setCornerRadius(dp(16));
        row.setBackground(card);
        row.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(7);
        parent.addView(row, lp);
    }

    private void chooseBuiltInConversationWallpaper(String address) {
        String[] choices = {"Mountain Lake Sunset", "Blue Twilight", "No wallpaper"};
        String[] values = {"mountain", "twilight", "none"};
        new AlertDialog.Builder(this).setTitle("Built-in wallpapers")
                .setItems(choices, (dialog, selected) -> {
                    appearance().edit().putString(conversationKey("builtin", address),
                            values[selected]).apply();
                    // Built-in selection replaces the conversation's previously chosen gallery photo.
                    conversationWallpaperFile(address).delete();
                    showConversationSettings();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void showConversationSettings() {
        if (currentAddress == null) { showSettings(); return; }
        final String address = currentAddress;
        visibleScreen = "conversation_settings";
        basePage("Conversation Settings", true);
        page.removeAllViews();
        status = text("", 12);
        page.setBackgroundColor(0xff111923);
        page.setPadding(dp(12), dp(12), dp(12), dp(8));

        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView back = text("‹", 31);
        back.setContentDescription("Return to conversation");
        back.setTextColor(0xffffffff);
        back.setGravity(android.view.Gravity.CENTER);
        back.setOnClickListener(v -> showConversationScreen(address));
        heading.addView(back, new LinearLayout.LayoutParams(dp(44), dp(48)));
        TextView title = text("Conversation Settings", 22);
        title.setTextColor(0xffffffff);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(heading);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(2), dp(8), dp(2), dp(20));
        scroll.addView(content);

        int initialBrightness = appearance().getInt(conversationKey("brightness", address), 88);
        int initialBlur = appearance().getInt(conversationKey("blur", address), 0);
        String builtIn = appearance().getString(conversationKey("builtin", address), "none");
        java.io.File userPhoto = conversationWallpaperFile(address);
        final String scene = builtIn;

        FrameLayout banner = new FrameLayout(this);
        if ("none".equals(scene)) banner.setBackgroundColor(0xff000000);
        else banner.setBackground(new ScenicLakeDrawable(scene, initialBrightness, initialBlur));
        TextView change = text("▣  Change Background", 17);
        change.setTextColor(0xffffffff);
        change.setGravity(android.view.Gravity.CENTER);
        change.setPadding(dp(15), dp(10), dp(15), dp(10));
        android.graphics.drawable.GradientDrawable buttonBg =
                new android.graphics.drawable.GradientDrawable();
        buttonBg.setColor(0xdf142637);
        buttonBg.setCornerRadius(dp(22));
        change.setBackground(buttonBg);
        FrameLayout.LayoutParams changeLp = new FrameLayout.LayoutParams(-2, -2,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        changeLp.bottomMargin = dp(14);
        banner.addView(change, changeLp);
        banner.setOnClickListener(v -> chooseBuiltInConversationWallpaper(address));
        android.graphics.drawable.GradientDrawable bannerBorder =
                new android.graphics.drawable.GradientDrawable();
        banner.setClipToOutline(true);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(-1, dp(176));
        heroLp.bottomMargin = dp(14);
        content.addView(banner, heroLp);

        addConversationSettingRow(content, "▧", "Choose from Gallery",
                userPhoto.exists() ? "Custom conversation photo selected" : "Use a photo on your phone",
                () -> { pendingConversationWallpaper = address;
                    chooseDocument("image/*", PICK_BACKGROUND); });
        addConversationSettingRow(content, "▣", "Built-in Wallpapers",
                "Mountain Lake Sunset, Blue Twilight, or none",
                () -> chooseBuiltInConversationWallpaper(address));

        TextView brightnessLabel = text("☼  Background Brightness   " + initialBrightness + "%", 15);
        brightnessLabel.setTextColor(0xfff2f6ff);
        brightnessLabel.setPadding(dp(10), dp(10), dp(10), 0);
        content.addView(brightnessLabel);
        SeekBar brightness = new SeekBar(this);
        brightness.setMax(150);
        brightness.setProgress(initialBrightness);
        content.addView(brightness);

        TextView blurLabel = text("◌  Background Blur   " + initialBlur, 15);
        blurLabel.setTextColor(0xfff2f6ff);
        blurLabel.setPadding(dp(10), dp(11), dp(10), 0);
        content.addView(blurLabel);
        SeekBar blur = new SeekBar(this);
        blur.setMax(10);
        blur.setProgress(initialBlur);
        content.addView(blur);

        Runnable previewWallpaper = () -> {
            int light = brightness.getProgress(), soft = blur.getProgress();
            brightnessLabel.setText("☼  Background Brightness   " + light + "%");
            blurLabel.setText("◌  Background Blur   " + soft);
            if ("none".equals(scene)) banner.setBackgroundColor(0xff000000);
            else banner.setBackground(new ScenicLakeDrawable(scene, light, soft));
        };
        SeekBar.OnSeekBarChangeListener sliderListener = new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                previewWallpaper.run();
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {
                appearance().edit()
                        .putInt(conversationKey("brightness", address), brightness.getProgress())
                        .putInt(conversationKey("blur", address), blur.getProgress()).apply();
            }
        };
        brightness.setOnSeekBarChangeListener(sliderListener);
        blur.setOnSeekBarChangeListener(sliderListener);

        TextView paletteTitle = text("Message Bubble Colour", 16);
        paletteTitle.setTextColor(0xffffffff);
        paletteTitle.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        paletteTitle.setPadding(dp(11), dp(17), dp(4), dp(10));
        content.addView(paletteTitle);

        int[] colors = {0xff2864e8,0xff0d9488,0xff9956d3,0xffef5350,0xffff8b24,0xff6b7280};
        LinearLayout palette = new LinearLayout(this);
        palette.setGravity(android.view.Gravity.CENTER_VERTICAL);
        palette.setPadding(dp(8), dp(1), dp(8), dp(10));
        int chosenColor = appearance().getInt(conversationKey("outgoing", address), 0xff2864e8);
        for (int color : colors) {
            TextView swatch = text(color == chosenColor ? "✓" : "", 17);
            swatch.setTextColor(0xffffffff);
            swatch.setGravity(android.view.Gravity.CENTER);
            android.graphics.drawable.GradientDrawable circle =
                    new android.graphics.drawable.GradientDrawable();
            circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            circle.setColor(color);
            circle.setStroke(dp(color == chosenColor ? 3 : 1),
                    color == chosenColor ? 0xffe6f5ff : 0x886e7890);
            swatch.setBackground(circle);
            swatch.setOnClickListener(v -> {
                appearance().edit().putInt(conversationKey("outgoing", address), color).apply();
                showConversationSettings();
            });
            LinearLayout.LayoutParams swatchLp = new LinearLayout.LayoutParams(0, dp(43), 1);
            swatchLp.leftMargin = dp(4);
            swatchLp.rightMargin = dp(4);
            palette.addView(swatch, swatchLp);
        }
        content.addView(palette);

        TextView previewLabel = text("Preview", 16);
        previewLabel.setTextColor(0xffffffff);
        previewLabel.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        previewLabel.setPadding(dp(11), dp(10), dp(4), dp(9));
        content.addView(previewLabel);

        FrameLayout preview = new FrameLayout(this);
        preview.setBackground(new ScenicLakeDrawable(scene, initialBrightness, initialBlur));
        LinearLayout examples = new LinearLayout(this);
        examples.setOrientation(LinearLayout.VERTICAL);
        examples.setPadding(dp(12), dp(13), dp(12), dp(13));

        TextView incoming = text("Hey! How's it going?", 15);
        incoming.setTextColor(0xffffffff);
        incoming.setPadding(dp(14), dp(11), dp(14), dp(11));
        android.graphics.drawable.GradientDrawable incomingBubble =
                new android.graphics.drawable.GradientDrawable();
        incomingBubble.setColor(0xff414956);
        incomingBubble.setCornerRadius(dp(20));
        incoming.setBackground(incomingBubble);
        examples.addView(incoming, new LinearLayout.LayoutParams(-2, -2));

        TextView outgoing = text("Pretty good! 😊", 15);
        outgoing.setTextColor(0xffffffff);
        outgoing.setPadding(dp(14), dp(11), dp(14), dp(11));
        android.graphics.drawable.GradientDrawable outgoingBubble =
                new android.graphics.drawable.GradientDrawable();
        outgoingBubble.setColor(chosenColor);
        outgoingBubble.setCornerRadius(dp(20));
        outgoing.setBackground(outgoingBubble);
        LinearLayout.LayoutParams outgoingLp = new LinearLayout.LayoutParams(-2, -2);
        outgoingLp.gravity = android.view.Gravity.END;
        outgoingLp.topMargin = dp(13);
        examples.addView(outgoing, outgoingLp);
        preview.addView(examples);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, dp(154));
        content.addView(preview, previewLp);

        addConversationSettingRow(content, "◉", "Incoming bubble colour",
                "Choose the colour of received messages", () -> chooseConversationBubbleColor(false));
        addConversationSettingRow(content, "Aa", "Conversation font & preview",
                "Font style, size and bold text", () -> showConversationFontSettings());
        addConversationSettingRow(content, "↺", "Reset conversation appearance",
                "Restore default colours, wallpaper and font", () -> {
                    appearance().edit()
                            .remove(conversationKey("outgoing", address))
                            .remove(conversationKey("incoming", address))
                            .remove(conversationKey("brightness", address))
                            .remove(conversationKey("blur", address))
                            .remove(conversationKey("builtin", address))
                            .remove(conversationKey("font", address))
                            .remove(conversationKey("font_size", address))
                            .remove(conversationKey("bold", address)).apply();
                    conversationWallpaperFile(address).delete();
                    showConversationSettings();
                });
        if (userPhoto.exists()) {
            addConversationSettingRow(content, "◫", "Preview gallery wallpaper",
                    "Open the brightness and blur photo preview", () -> showWallpaperPreview());
        }

        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        previewWallpaper.run();
    }

    private void showConversationFontSettings() {
        if (currentAddress == null) return;
        final String address = currentAddress;
        String[] fonts = {"Use global font", "System default", "Modern", "Classic", "Rounded", "Handwritten", "Monospace", "Custom"};
        String savedFont = appearance().getString(conversationKey("font", address), "Use global font");
        int selectedFont = 0;
        for (int i=0;i<fonts.length;i++) if (fonts[i].equals(savedFont)) selectedFont=i;
        int savedSize = appearance().getInt(conversationKey("font_size", address), appearance().getInt("font_size",16));
        boolean savedBold = appearance().getBoolean(conversationKey("bold", address), appearance().getBoolean("bold",false));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16),dp(8),dp(16),dp(4));
        TextView preview = new TextView(this);
        preview.setText("Preview message\nThis is how your messages will look.");
        preview.setTextSize(savedSize);
        preview.setPadding(dp(14),dp(12),dp(14),dp(12));
        android.graphics.drawable.GradientDrawable previewBubble = new android.graphics.drawable.GradientDrawable();
        previewBubble.setColor(0xffe8edf5);
        previewBubble.setCornerRadius(dp(16));
        preview.setBackground(previewBubble);
        content.addView(preview,new LinearLayout.LayoutParams(-1,-2));
        TextView fontLabel = text("Font: " + fonts[selectedFont],14);
        content.addView(fontLabel);
        Button fontButton = new Button(this);
        fontButton.setText("Choose font");
        content.addView(fontButton);
        final int[] fontChoice={selectedFont};
        TextView sizeLabel = text("Font size: "+savedSize+" sp",14);
        content.addView(sizeLabel);
        SeekBar size = new SeekBar(this);
        size.setMax(20); size.setProgress(savedSize-12);
        content.addView(size);
        android.widget.CheckBox bold = new android.widget.CheckBox(this);
        bold.setText("Bold text");
        bold.setChecked(savedBold);
        content.addView(bold);
        Runnable updatePreview = () -> {
            String name=fonts[fontChoice[0]];
            android.graphics.Typeface face;
            if ("Use global font".equals(name)) face=selectedMessageTypeface();
            else if ("Modern".equals(name)) face=android.graphics.Typeface.create("sans-serif-light",0);
            else if ("Classic".equals(name)) face=android.graphics.Typeface.SERIF;
            else if ("Rounded".equals(name)) face=android.graphics.Typeface.create("sans-serif-rounded",0);
            else if ("Handwritten".equals(name)) face=android.graphics.Typeface.create("casual",0);
            else if ("Monospace".equals(name)) face=android.graphics.Typeface.MONOSPACE;
            else if ("Custom".equals(name)) {
                android.graphics.Typeface custom=selectedMessageTypeface();
                face=custom;
            } else face=android.graphics.Typeface.DEFAULT;
            preview.setTypeface(face,bold.isChecked()?android.graphics.Typeface.BOLD:android.graphics.Typeface.NORMAL);
            preview.setTextSize(size.getProgress()+12);
            fontLabel.setText("Font: "+name);
            sizeLabel.setText("Font size: "+(size.getProgress()+12)+" sp");
        };
        fontButton.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Conversation font")
                .setItems(fonts,(d,which)->{fontChoice[0]=which;updatePreview.run();}).show());
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int value,boolean fromUser){updatePreview.run();}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        bold.setOnCheckedChangeListener((button,checked)->updatePreview.run());
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Conversation font & preview").setView(content)
                .setPositiveButton("Apply",(d,which)->{
                    android.content.SharedPreferences.Editor edit=appearance().edit();
                    if(fontChoice[0]==0) edit.remove(conversationKey("font",address));
                    else edit.putString(conversationKey("font",address),fonts[fontChoice[0]]);
                    edit.putInt(conversationKey("font_size",address),size.getProgress()+12);
                    edit.putBoolean(conversationKey("bold",address),bold.isChecked()).apply();
                    if(currentAddress!=null && normalizeConversationAddress(currentAddress).equals(normalizeConversationAddress(address))) loadConversation(address);
                }).setNeutralButton("Use global settings",(d,which)->{
                    appearance().edit().remove(conversationKey("font",address))
                            .remove(conversationKey("font_size",address)).remove(conversationKey("bold",address)).apply();
                    if(currentAddress!=null && normalizeConversationAddress(currentAddress).equals(normalizeConversationAddress(address))) loadConversation(address);
                }).setNegativeButton("Cancel",null).create();
        dialog.show();
        updatePreview.run();
    }

    private void chooseConversationBubbleColor(boolean outgoing) {
        String[] names={"Default blue","Sky blue","Teal","Purple","Rose","Slate","Green"};
        int[] colors={0xff2864e8,0xff1687d9,0xff0d9488,0xff7654c8,0xffd14f78,0xff526273,0xff238653};
        new AlertDialog.Builder(this).setTitle(outgoing?"This conversation's outgoing bubbles":"This conversation's incoming bubbles").setItems(names,(dialog,which)->{
            int selected=colors[which];
            if(!outgoing&&which==0) selected=appearance().getBoolean("dark",false)?0xff263746:0xffffffff;
            appearance().edit().putInt(conversationKey(outgoing?"outgoing":"incoming",currentAddress),selected).apply();
            if ("chat".equals(visibleScreen)) loadConversation(currentAddress);
            else if ("conversation_settings".equals(visibleScreen)) showConversationSettings();
        }).setNegativeButton("Cancel",null).show();
    }

    private void chooseBubbleColor(boolean outgoing) {
        String[] names = {"Default blue", "Sky blue", "Teal", "Purple", "Rose", "Slate", "Green"};
        int[] colors = {0xff2864e8, 0xff1687d9, 0xff0d9488, 0xff7654c8, 0xffd14f78, 0xff526273, 0xff238653};
        new AlertDialog.Builder(this)
                .setTitle(outgoing ? "Outgoing bubble color" : "Incoming bubble color")
                .setItems(names, (dialog, which) -> {
                    int selected = colors[which];
                    if (!outgoing && which == 0) selected = isDarkMode() ? 0xff263746 : 0xffffffff;
                    appearance().edit().putInt(outgoing ? "bubble_outgoing" : "bubble_incoming", selected).apply();
                    if (currentAddress != null) loadConversation(currentAddress);
                }).setNegativeButton("Cancel", null).show();
    }

    private int inboxAccent(int original) {
        int chosen = appearance().getInt("inbox_accent", 0xff15bf70);
        if (chosen == 0xff15bf70) return original;
        float[] base = new float[3], target = new float[3];
        android.graphics.Color.colorToHSV(original, base);
        android.graphics.Color.colorToHSV(chosen, target);
        base[0] = target[0];
        base[1] = Math.min(1f, base[1] * target[1] / 0.89f);
        base[2] = Math.max(base[2] * 0.55f, Math.min(1f, base[2] * target[2] / 0.75f));
        return android.graphics.Color.HSVToColor(base);
    }

    private void showInboxAccentPicker() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(12), dp(20), dp(12));
        int current = appearance().getInt("inbox_accent", 0xff15bf70);
        TextView preview = text("Color preview", 18);
        preview.setGravity(android.view.Gravity.CENTER);
        preview.setPadding(0, dp(16), 0, dp(16));
        panel.addView(preview);
        int[] channels = {android.graphics.Color.red(current), android.graphics.Color.green(current), android.graphics.Color.blue(current)};
        String[] labels = {"Red", "Green", "Blue"};
        Runnable refresh = () -> {
            int c = android.graphics.Color.rgb(channels[0], channels[1], channels[2]);
            preview.setBackgroundColor(c);
            preview.setTextColor((channels[0]*299+channels[1]*587+channels[2]*114)/1000 > 140 ? 0xff000000 : 0xffffffff);
            preview.setText(String.format(java.util.Locale.ROOT, "#%06X", c & 0xffffff));
        };
        for (int i=0;i<3;i++) {
            final int index=i;
            panel.addView(text(labels[i], 14));
            android.widget.SeekBar slider = new android.widget.SeekBar(this);
            slider.setMax(255);
            slider.setProgress(channels[i]);
            slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(android.widget.SeekBar bar, int value, boolean user) { channels[index]=value; refresh.run(); }
                public void onStartTrackingTouch(android.widget.SeekBar bar) {}
                public void onStopTrackingTouch(android.widget.SeekBar bar) {}
            });
            panel.addView(slider);
        }
        refresh.run();
        new AlertDialog.Builder(this).setTitle("Inbox accent color").setView(panel)
            .setPositiveButton("Apply", (d,w) -> {
                appearance().edit().putInt("inbox_accent", android.graphics.Color.rgb(channels[0],channels[1],channels[2])).apply();
                showHomeScreen();
            }).setNeutralButton("Reset green", (d,w) -> {
                appearance().edit().remove("inbox_accent").apply();
                showHomeScreen();
            }).setNegativeButton("Cancel", null).show();
    }

    private void showSettings() {
        visibleScreen = "settings";
        currentAddress = null;
        simSelector = null;
        simControlRow = null;
        body = null;
        messageScroll = null;
        basePage("Settings", true);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        options.setPadding(0, dp(10), 0, dp(16));
        scroll.addView(options);
        String[] choices = {"Light / dark theme", "Conversation display size",
                "Font style", "Import TTF / OTF font",
                "Font size", "Bold / regular", "Choose background photo",
                "Background: full / half screen", "Remove background photo",
                "SIM & SMS settings", "Customize SIM cards", "Outgoing bubble color", "Incoming bubble color", "Inbox accent color"};
        for (int i = 0; i < choices.length; i++) {
            if (i == 0 || i == 6 || i == 9 || i == 11) {
                String heading = i == 0 ? "APPEARANCE" : i == 6 ? "WALLPAPERS" :
                        i == 9 ? "SIM CARDS" : "MESSAGE BUBBLES";
                TextView section = text(heading, 11);
                section.setTextColor(0xff78a6ff);
                section.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
                section.setPadding(dp(12), dp(18), dp(12), dp(8));
                options.addView(section);
            }
            final int choice = i;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(12), dp(14), dp(12));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(isDarkMode() ? 0xff223143 : 0xffffffff);
            bg.setCornerRadius(dp(12));
            row.setBackground(bg);
            TextView name = text(choices[i], 15);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView chevron = text("›", 23);
            chevron.setGravity(android.view.Gravity.CENTER);
            chevron.setTextColor(0xff6b97eb);
            row.addView(chevron, new LinearLayout.LayoutParams(dp(20), -2));
            row.setOnClickListener(v -> openSettingOption(choice));
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            rowLp.bottomMargin = dp(6);
            options.addView(row, rowLp);
        }
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        appendBottomNavigation("Settings");
    }

    private void openSettingOption(int which) {
            switch (which) {
                case 13: showInboxAccentPicker(); break;
                case 1:
                    new AlertDialog.Builder(this)
                            .setTitle("Conversation display size")
                            .setSingleChoiceItems(new String[]{"Standard", "Large", "Extra large"},
                                    conversationDisplaySize(), (dialog, selected) -> {
                                        appearance().edit().putInt("conversation_display_size", selected).apply();
                                        dialog.dismiss();
                                        showHomeScreen();
                                    })
                            .setNegativeButton("Cancel", null).show();
                    break;
                case 0:
                    new AlertDialog.Builder(this).setTitle("Theme").setItems(new String[]{"Light", "Dark"}, (d, selected) -> {
                        appearance().edit().putBoolean("dark", selected == 1).apply();
                        recreate();
                    }).show();
                    break;
                case 2:
                    String[] fonts = {"System default", "Modern", "Classic", "Rounded", "Handwritten", "Monospace", "Custom"};
                    new AlertDialog.Builder(this).setTitle("Font style").setItems(fonts, (d, selected) -> {
                        appearance().edit().putString("font", fonts[selected]).apply();
                        applyAppearance();
                    }).show();
                    break;
                case 3: chooseDocument("*/*", PICK_FONT); break;
                case 4:
                    SeekBar size = new SeekBar(this);
                    size.setMax(20);
                    size.setProgress(appearance().getInt("font_size", 16) - 12);
                    new AlertDialog.Builder(this).setTitle("Font size: 12–32 sp").setView(size)
                            .setPositiveButton("Apply", (d, selected) -> {
                                appearance().edit().putInt("font_size", size.getProgress() + 12).apply();
                                applyAppearance();
                            }).setNegativeButton("Cancel", null).show();
                    break;
                case 5:
                    appearance().edit().putBoolean("bold", !appearance().getBoolean("bold", false)).apply();
                    applyAppearance();
                    break;
                case 6: chooseDocument("image/*", PICK_BACKGROUND); break;
                case 7:
                    new AlertDialog.Builder(this).setTitle("Photo background")
                            .setItems(new String[]{"Full screen", "Half screen"}, (d, selected) -> {
                                appearance().edit().putString("background_mode", selected == 0 ? "full" : "half").apply();
                                applyAppearance();
                            }).show();
                    break;
                case 8:
                    appearance().edit().remove("background_mode").apply();
                    deleteFile("message_background");
                    applyAppearance();
                    break;
                case 9: openSimSettings(); break;
                case 10: showSimCustomization(); break;
                case 11: chooseBubbleColor(true); break;
                case 12: chooseBubbleColor(false); break;
            }
    }

    private void applyAppearance() {
        if (body == null) return;
        boolean dark = isDarkMode() || "chat".equals(visibleScreen);
        int foreground = dark ? 0xfff4f4f4 : 0xff202124;
        int size = appearance().getInt("font_size", 16);
        String font = appearance().getString("font", "System default");
        android.graphics.Typeface face = android.graphics.Typeface.DEFAULT;
        if ("Modern".equals(font)) face = android.graphics.Typeface.create("sans-serif-light", 0);
        else if ("Classic".equals(font)) face = android.graphics.Typeface.SERIF;
        else if ("Rounded".equals(font)) face = android.graphics.Typeface.create("sans-serif-rounded", 0);
        else if ("Handwritten".equals(font)) face = android.graphics.Typeface.create("casual", 0);
        else if ("Monospace".equals(font)) face = android.graphics.Typeface.MONOSPACE;
        else if ("Custom".equals(font)) {
            try { face = android.graphics.Typeface.createFromFile(new java.io.File(getFilesDir(), "custom_font.ttf")); }
            catch (Exception ignored) {}
        }
        int style = appearance().getBoolean("bold", false) ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL;



        body.setTextColor(foreground);
        body.setTextSize(size);
        body.setTypeface(face, style);
        if (rootLayout != null)
            rootLayout.setBackgroundColor("chat".equals(visibleScreen) ? 0xff000000 :
                    (dark ? 0xff121212 : 0xfffafafa));
        if (messageScroll != null) messageScroll.setBackgroundColor(dark ? 0xff000000 : 0xffeef2f7);
        // Keep the chat frame black; optional wallpapers belong inside the message area.
        if ("chat".equals(visibleScreen)) return;
        try {
            java.io.File photo = new java.io.File(getFilesDir(), "message_background");
            if (photo.exists()) {
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(photo.getAbsolutePath(), bounds);
                int sample = 1;
                while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2;
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                options.inSampleSize = sample;
                options.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
                android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeFile(photo.getAbsolutePath(), options);
                if (bitmap != null) {
                    android.graphics.drawable.BitmapDrawable drawable = new android.graphics.drawable.BitmapDrawable(getResources(), bitmap);
                    drawable.setGravity(android.view.Gravity.FILL);
                    if ("half".equals(appearance().getString("background_mode", "full"))) messageScroll.setBackground(drawable);
                    else rootLayout.setBackground(drawable);
                }
            }
        } catch (Exception ignored) {}
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_RECIPIENT) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                try (Cursor cursor = getContentResolver().query(data.getData(),
                        new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER},
                        null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && number != null) {
                        String chosenNumber = cursor.getString(0);
                        if (chosenNumber != null) {
                            number.setText(chosenNumber);
                            number.setSelection(number.length());
                        }
                    }
                } catch (Exception error) {
                    Toast.makeText(this, "Unable to read that contact.",
                            Toast.LENGTH_SHORT).show();
                }
            }
            return;
        }
        if (request == REQUEST_DEFAULT_SMS) requestSmsPermissions();
        if (request == PICK_BACKGROUND && result != RESULT_OK) pendingConversationWallpaper = null;
        if (request == PICK_MMS_IMAGE) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                pendingMmsImage = data.getData();
                showMmsPreview();
            }
            return;
        }
        if (result == RESULT_OK && data != null && data.getData() != null
                && (request == PICK_BACKGROUND || request == PICK_FONT)) {
            try {
                String filename = request == PICK_BACKGROUND
                        ? (pendingConversationWallpaper == null ? "message_background" :
                           "conversation_wallpaper_" + Integer.toHexString(normalizeConversationAddress(pendingConversationWallpaper).hashCode()))
                        : "custom_font.ttf";
                java.io.File target = new java.io.File(getFilesDir(), filename);
                try (java.io.InputStream input = getContentResolver().openInputStream(data.getData());
                     java.io.OutputStream output = new java.io.FileOutputStream(target)) {
                    if (input == null) throw new java.io.IOException("Unable to open file");
                    byte[] buffer = new byte[8192];
                    long total = 0;
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        total += count;
                        if (total > 25L * 1024L * 1024L) throw new java.io.IOException("File exceeds 25 MB");
                        output.write(buffer, 0, count);
                    }
                }
                if (request == PICK_FONT) {
                    android.graphics.Typeface.createFromFile(target);
                    appearance().edit().putString("font", "Custom").apply();
                }
                applyAppearance();
                if (request == PICK_BACKGROUND && pendingConversationWallpaper != null) {
                    if (currentAddress != null &&
                            normalizeConversationAddress(currentAddress).equals(
                                    normalizeConversationAddress(pendingConversationWallpaper))) {
                        if ("conversation_settings".equals(visibleScreen)) showConversationSettings();
                        else applyConversationAppearance(currentAddress);
                    }
                    pendingConversationWallpaper = null;
                }
            } catch (Exception e) {
                pendingConversationWallpaper = null;
                Toast.makeText(this, "Import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    

    private void showSimCustomization() {
        if (Build.VERSION.SDK_INT < 22) {
            Toast.makeText(this, "SIM customization requires Android 5.1 or newer.", Toast.LENGTH_LONG).show();
            return;
        }
        java.util.List<SubscriptionInfo> sims = activeSims;
        if (sims == null || sims.isEmpty()) {
            Toast.makeText(this, "No active SIM cards were found. Check phone permissions first.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] choices = new String[sims.size() + 1];
        for (int i=0;i<sims.size();i++) choices[i] = simDisplayName(sims.get(i)) + " (slot " + (sims.get(i).getSimSlotIndex()+1) + ")";
        choices[sims.size()] = "Display options";
        new AlertDialog.Builder(this).setTitle("Customize SIM cards").setItems(choices,(d,which)->{
            if (which == sims.size()) { showSimDisplayOptions(); return; }
            SubscriptionInfo info = sims.get(which);
            int slot = Math.max(0, info.getSimSlotIndex());
            EditText name = new EditText(this);
            name.setSingleLine(true);
            name.setHint("SIM name (e.g. Rogers)");
            name.setText(simPrefs().getString(simPrefKey("name",slot), ""));
            String[] colors = {"Blue","Green","Purple","Orange","Red","Teal","Pink"};
            int[] values = {0xff2864e8,0xff238653,0xff7654c8,0xffd97706,0xffdc3545,0xff0d9488,0xffd14f78};
            int selected = 0, current = simAccentColor(slot);
            for(int i=0;i<values.length;i++) if(values[i]==current) selected=i;
            final int[] chosen = {selected};
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(16),dp(8),dp(16),0);
            box.addView(text("Display name",13));
            box.addView(name);
            Button color = new Button(this);
            color.setText("SIM color: "+colors[selected]);
            color.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("SIM color").setItems(colors,(cd,ci)->{
                chosen[0]=ci; color.setText("SIM color: "+colors[ci]);
            }).show());
            box.addView(color);
            EditText manual = new EditText(this);
            manual.setSingleLine(true);
            manual.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
            manual.setHint("Optional phone number (for last four digits)");
            manual.setText(simPrefs().getString(simPrefKey("manual_number",slot),""));
            box.addView(text("Manual number (used only if Android can't read it)",12));
            box.addView(manual);
            new AlertDialog.Builder(this).setTitle(choices[which]).setView(box)
                    .setPositiveButton("Save",(sd,sw)->{
                        simPrefs().edit().putString(simPrefKey("name",slot),name.getText().toString().trim())
                                .putInt(simPrefKey("color",slot),values[chosen[0]])
                                .putString(simPrefKey("manual_number",slot),manual.getText().toString().trim()).apply();
                        refreshSimChoices();
                    }).setNegativeButton("Cancel",null).show();
        }).setNegativeButton("Close",null).show();
    }

    private void showSimDisplayOptions() {
        boolean show = simPrefs().getBoolean("show_last_four",true);
        new AlertDialog.Builder(this).setTitle("SIM display options")
                .setMultiChoiceItems(new String[]{"Show last four phone-number digits"},new boolean[]{show},(d,which,checked)->{
                    simPrefs().edit().putBoolean("show_last_four",checked).apply();
                    refreshSimChoices();
                }).setPositiveButton("Done",null).show();
    }

    private void openSimSettings() {
        // Jump directly to Android's SIM settings so the user does not need
        // to navigate through the Settings menus to choose the SMS SIM.
        Intent simSettings = new Intent("android.settings.SIM_SETTINGS");
        try {
            startActivity(simSettings);
        } catch (Exception unavailable) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS));
            } catch (Exception ignored) {
                status.setText("SIM settings are not available on this device. Open Android Settings > SIMs manually.");
            }
        }
    }

    private void handleComposeIntent(Intent intent) {
        if (intent == null) return;
        Uri data = intent.getData();
        if (data != null && number != null) {
            String recipient = data.getSchemeSpecificPart();
            if (recipient != null) number.setText(recipient);
        }
        if (body != null && Intent.ACTION_SENDTO.equals(intent.getAction())) {
            String sharedText = intent.getStringExtra("sms_body");
            if (sharedText != null) body.setText(sharedText);
        } else if (body != null && Intent.ACTION_SEND.equals(intent.getAction())
                && "text/plain".equals(intent.getType())) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (shared != null) body.setText(shared);
        }
    }

    private void requestDefaultSmsRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager roles = getSystemService(RoleManager.class);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS)
                    && !roles.isRoleHeld(RoleManager.ROLE_SMS)) {
                status.setText("Please choose Simple Messages Beta as your default SMS app to enable SMS handling.");
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_SMS), REQUEST_DEFAULT_SMS);
                return;
            }
        } else if (!getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(this))) {
            Intent change = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT);
            change.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, getPackageName());
            startActivityForResult(change, REQUEST_DEFAULT_SMS);
            return;
        }
        requestSmsPermissions();
    }

    private void requestSmsPermissions() {
        if (Build.VERSION.SDK_INT >= 23 && (!allowed(Manifest.permission.READ_SMS)
                || !allowed(Manifest.permission.RECEIVE_SMS)
                || !allowed(Manifest.permission.SEND_SMS)
                || !allowed(Manifest.permission.READ_PHONE_STATE)
                || !allowed(Manifest.permission.READ_PHONE_NUMBERS))) {
            requestPermissions(new String[] { Manifest.permission.READ_SMS,
                    Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS,
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.READ_PHONE_NUMBERS }, REQUEST_SMS_PERMISSIONS);
        } else {
            loadMessages();
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == REQUEST_SMS_PERMISSIONS) { refreshSimChoices(); loadMessages(); }
        else if (request == 103) { showContactsScreen(); }
    }

    private android.content.BroadcastReceiver incomingRefreshReceiver;

    @Override protected void onResume() {
        super.onResume();
        if (incomingRefreshReceiver == null) {
            incomingRefreshReceiver = new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    String incomingAddress = intent.getStringExtra("address");
                    if (incomingAddress == null) incomingAddress = currentAddress;
                    if (currentAddress != null && incomingAddress != null
                            && normalizeConversationAddress(currentAddress).equals(normalizeConversationAddress(incomingAddress))) {
                        loadConversation(currentAddress);
                    } else if (currentAddress == null && "messages".equals(visibleScreen)) {
                        loadMessages();
                    }
                }
            };
            android.content.IntentFilter filter = new android.content.IntentFilter("com.keebocs.simplemessages.NEW_SMS");
            filter.addAction("com.keebocs.simplemessages.RECEIPT_UPDATED");
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(incomingRefreshReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(incomingRefreshReceiver, filter);
        }
        if (allowed(Manifest.permission.READ_SMS)) {
            if ("chat".equals(visibleScreen) && currentAddress != null && messages != null) {
                loadConversation(currentAddress);
            } else if ("messages".equals(visibleScreen)) {
                loadMessages();
            }
        }
        if (simSelector != null) refreshSimChoices();
    }

    @Override protected void onPause() {
        super.onPause();
        if (incomingRefreshReceiver != null) {
            try { unregisterReceiver(incomingRefreshReceiver); } catch (IllegalArgumentException ignored) { }
            incomingRefreshReceiver = null;
        }
    }

    private String normalizeConversationAddress(String address) {
        if (address == null) return "";
        String trimmed = address.trim();
        String digits = trimmed.replaceAll("[^0-9]", "");
        // Treat North American local and +1 formats as the same conversation.
        if (digits.length() == 10) return "+1" + digits;
        if (digits.length() == 11 && digits.startsWith("1")) return "+" + digits;
        return digits.isEmpty() ? trimmed.toLowerCase(java.util.Locale.ROOT) : "+" + digits;
    }

    private void loadMessages() {
        if (!allowed(Manifest.permission.READ_SMS)) {
            if (status != null) status.setText("SMS read permission is required.");
            return;
        }
        if (!"messages".equals(visibleScreen) || currentAddress != null || conversationList == null) return;
        int loadId = ++homeLoadVersion;
        LinearLayout target = conversationList;
        target.removeAllViews();
        if (status != null) status.setText("Loading messages…");
        dataWorker.execute(() -> {
            java.util.LinkedHashMap<String, String[]> latest = new java.util.LinkedHashMap<>();
            try (Cursor cursor = getContentResolver().query(Telephony.Sms.CONTENT_URI,
                    new String[]{"address","body","date","type","read"}, null, null, "date DESC")) {
                if (cursor != null) while (cursor.moveToNext() && latest.size() < 200) {
                    String address = cursor.getString(0);
                    String key = normalizeConversationAddress(address);
                    if (!key.isEmpty() && !latest.containsKey(key)) {
                        latest.put(key, new String[]{address, cursor.getString(1),
                                cursor.getString(2), cursor.getString(3), cursor.getString(4)});
                    }
                }
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (loadId == homeLoadVersion && "messages".equals(visibleScreen) && status != null)
                        status.setText("Unable to read SMS messages: " + error.getMessage());
                });
                return;
            }
            java.util.ArrayList<String[]> rows = new java.util.ArrayList<>(latest.values());
            java.util.Collections.sort(rows, (left, right) ->
                    Boolean.compare(hasConversationFlag("pinned", right[0]),
                            hasConversationFlag("pinned", left[0])));
            runOnUiThread(() -> {
                if (loadId != homeLoadVersion || !"messages".equals(visibleScreen)
                        || target != conversationList) return;
                if (status != null) status.setText("");
                if (rows.isEmpty()) {
                    TextView empty = text("No conversations yet. Tap + to start.", 15);
                    empty.setPadding(dp(16), dp(24), dp(16), dp(24));
                    empty.setTextColor(0xffb3c4d8);
                    target.addView(empty);
                } else renderHomeBatch(target, rows, 0, loadId);
            });
        });
    }

    // Compact conversation timestamps: time today, relative yesterday, date otherwise.
    private String formatConversationTimestamp(long timestamp) {
        if (timestamp <= 0) return "";
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar day = java.util.Calendar.getInstance();
        day.setTimeInMillis(timestamp);
        if (now.get(java.util.Calendar.YEAR) == day.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == day.get(java.util.Calendar.DAY_OF_YEAR))
            return new java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
                    .format(new java.util.Date(timestamp));
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (now.get(java.util.Calendar.YEAR) == day.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == day.get(java.util.Calendar.DAY_OF_YEAR))
            return "Yesterday";
        String format = now.get(java.util.Calendar.YEAR) == day.get(java.util.Calendar.YEAR)
                ? "MMM d" : "MMM d, yyyy";
        return new java.text.SimpleDateFormat(format, java.util.Locale.getDefault())
                .format(new java.util.Date(timestamp));
    }

    private void renderHomeBatch(LinearLayout target, java.util.ArrayList<String[]> rows,
            int start, int loadId) {
        if (loadId != homeLoadVersion || !"messages".equals(visibleScreen)
                || target != conversationList) return;
        int end = Math.min(start + 10, rows.size());
        int displaySize = conversationDisplaySize();
        int visibleCount = 0;
        String query = search == null ? "" :
                search.getText().toString().toLowerCase(java.util.Locale.ROOT);
        for (int i=start;i<end;i++) {
            String[] entry = rows.get(i);
            final String address = entry[0];
            boolean pinned = hasConversationFlag("pinned", address);
            boolean archived = hasConversationFlag("archived", address);
            boolean group = address != null && (address.contains(",") || address.contains(";"));
            boolean matches = "Archived".equals(activeFilter) ? archived
                    : !archived && ("Groups".equals(activeFilter) ? group :
                    "Personal".equals(activeFilter) ? !group : true);
            if (!matches) continue;
            visibleCount++;
            // Dedicated sections are part of the approved light Messages screen.
            // Render labels when the first matching row for that group is reached.
            String section = pinned && !"Archived".equals(activeFilter) ? "Pinned" : "Recent";
            boolean sectionExists = false;
            for (int sectionIndex = 0; sectionIndex < target.getChildCount(); sectionIndex++) {
                Object tag = target.getChildAt(sectionIndex).getTag();
                if (("section:" + section).equals(tag)) { sectionExists = true; break; }
            }
            if (!sectionExists) {
                TextView header = text(section,
                        displaySize == 0 ? 12 : displaySize == 1 ? 14 : 16);
                header.setTag("section:" + section);
                header.setTextColor(inboxAccent(0xff9dd7b8));
                header.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
                header.setLetterSpacing(0.01f);
                header.setPadding(dp(7), dp(13), dp(4), dp(8));
                if ("Pinned".equals(section)) header.setText("📌  Pinned");
                target.addView(header, new LinearLayout.LayoutParams(-1, -2));
            }
            String preview = entry[1] == null ? "" : entry[1];
            long stamp = 0;
            try { stamp = Long.parseLong(entry[2]); } catch (Exception ignored) { }
            String when = formatConversationTimestamp(stamp);
            boolean unread = "1".equals(entry[3]) && "0".equals(entry[4]);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(displaySize == 0 ? 8 : displaySize == 1 ? 10 : 13),
                    dp(10), dp(displaySize == 0 ? 8 : displaySize == 1 ? 10 : 13));
            android.graphics.drawable.GradientDrawable modernRow =
                    new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        new int[]{pinned ? inboxAccent(0xff1a3e2b) : inboxAccent(0xff14271e), inboxAccent(0xff101f19)});
            modernRow.setCornerRadius(dp(14));
            modernRow.setStroke(dp(1), pinned ? inboxAccent(0xff337f53) : inboxAccent(0xff234333));
            row.setBackground(modernRow);
            TextView avatar = text("", displaySize == 2 ? 26 : 23);
            avatar.setGravity(android.view.Gravity.CENTER);
            styleContactAvatar(avatar, address);
            int avatarSize = displaySize == 0 ? 48 : displaySize == 1 ? 56 : 64;
            row.addView(avatar, new LinearLayout.LayoutParams(dp(avatarSize), dp(avatarSize)));
            LinearLayout details = new LinearLayout(this);
            details.setOrientation(LinearLayout.VERTICAL);
            details.setPadding(dp(12), 0, dp(6), 0);
            TextView name = text(contactDisplayName(address),
                    displaySize == 0 ? 16 : displaySize == 1 ? 18 : 21);
            name.setTextColor(0xfff4f7ff);
            name.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView snippet = text(preview,
                    displaySize == 0 ? 14 : displaySize == 1 ? 16 : 18);
            snippet.setTextColor(inboxAccent(0xffa8c2b1));
            snippet.setSingleLine(true);
            snippet.setEllipsize(android.text.TextUtils.TruncateAt.END);
            if (unread) {
                snippet.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
                snippet.setTextColor(0xfff1f5ff);
            }
            LinearLayout nameLine = new LinearLayout(this);
            nameLine.setGravity(android.view.Gravity.CENTER_VERTICAL);
            nameLine.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            if (pinned) {
                TextView pinMarker = text("◆", 12);
                pinMarker.setTextColor(inboxAccent(0xff48d58b));
                pinMarker.setContentDescription("Pinned");
                nameLine.addView(pinMarker);
            }
            details.addView(nameLine);
            LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, -2);
            previewLp.topMargin = dp(3);
            details.addView(snippet, previewLp);
            row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout metadata = new LinearLayout(this);
            metadata.setGravity(android.view.Gravity.END);
            metadata.setOrientation(LinearLayout.VERTICAL);
            TextView time = text(when,
                    displaySize == 0 ? 11 : displaySize == 1 ? 12 : 14);
            time.setTextColor(unread ? inboxAccent(0xff52de9b) : inboxAccent(0xffa7c6b4));
            time.setGravity(android.view.Gravity.END);
            metadata.addView(time);
            if (unread) {
                TextView unreadMarker = text("●", 20);
                unreadMarker.setTextColor(inboxAccent(0xff24d97c));
                unreadMarker.setContentDescription("Unread message");
                unreadMarker.setGravity(android.view.Gravity.CENTER);
                LinearLayout.LayoutParams markerLp =
                        new LinearLayout.LayoutParams(dp(22), dp(25));
                markerLp.gravity = android.view.Gravity.END;
                markerLp.topMargin = dp(5);
                metadata.addView(unreadMarker, markerLp);
            }
            row.addView(metadata, new LinearLayout.LayoutParams(-2, -2));
            row.setTag((contactDisplayName(address) + " " + address + " " + preview)
                    .toLowerCase(java.util.Locale.ROOT));
            row.setVisibility(row.getTag().toString().contains(query) ? View.VISIBLE : View.GONE);
            row.setOnClickListener(v -> showConversationScreen(address));
            row.setOnLongClickListener(v -> {
                String pinLabel = hasConversationFlag("pinned", address)
                        ? "Unpin conversation" : "Pin conversation";
                String archiveLabel = hasConversationFlag("archived", address)
                        ? "Unarchive conversation" : "Archive conversation";
                new AlertDialog.Builder(this).setTitle(contactDisplayName(address))
                        .setItems(new String[]{pinLabel, archiveLabel}, (dialog, selected) -> {
                            if (selected == 0) setConversationFlag("pinned", address,
                                    !hasConversationFlag("pinned", address));
                            else setConversationFlag("archived", address,
                                    !hasConversationFlag("archived", address));
                            loadMessages();
                        }).show();
                return true;
            });
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            rowLp.bottomMargin = dp(4);
            target.addView(row, rowLp);
            row.post(() -> bindContactPresentation(address, avatar, name));
        }
        if (end < rows.size()) target.post(() -> renderHomeBatch(target, rows, end, loadId));
        else if (target.getChildCount() == 0) {
            TextView empty = text("No " + activeFilter.toLowerCase(java.util.Locale.ROOT) + " conversations.", 15);
            empty.setTextColor(0xffb3c4d8);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setPadding(dp(12), dp(30), dp(12), dp(30));
            target.addView(empty);
        }
    }

    private static final int PICK_MMS_IMAGE = 7103;
    private Uri pendingMmsImage = null;

    private void showMmsPreview() {
        if (pendingMmsImage == null) return;
        ImageView preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setMaxHeight(dp(280));
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                android.graphics.ImageDecoder.Source source = android.graphics.ImageDecoder.createSource(getContentResolver(), pendingMmsImage);
                preview.setImageBitmap(android.graphics.ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    float scale = Math.min(1f, 720f / Math.max(w,h));
                    decoder.setTargetSize(Math.max(1, (int)(w*scale)), Math.max(1, (int)(h*scale)));
                }));
            } else preview.setImageURI(pendingMmsImage);
        } catch (Exception e) {
            pendingMmsImage = null;
            Toast.makeText(this, "Unable to preview picture", Toast.LENGTH_SHORT).show();
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Picture message · MMS")
                .setView(preview)
                .setPositiveButton("Attach", (d, w) -> {
                    if (body != null) body.setHint("Multimedia message · MMS");
                })
                .setNegativeButton("Remove", (d, w) -> {
                    pendingMmsImage = null;
                    if (body != null) body.setHint("Text message · SMS");
                }).create();
        dialog.setOnCancelListener(d -> {
            pendingMmsImage = null;
            if (body != null) body.setHint("Text message · SMS");
        });
        dialog.show();
    }

    private void chooseMmsImage() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("image/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(Intent.createChooser(pick,"Choose a picture"),PICK_MMS_IMAGE); }
        catch(Exception e) { Toast.makeText(this,"No photo picker is available.",Toast.LENGTH_SHORT).show(); }
    }

    private void launchMmsComposer() {
        if (pendingMmsImage == null) {
            Toast.makeText(this,"Choose a picture first.",Toast.LENGTH_SHORT).show();
            return;
        }
        String recipients = number == null ? "" : number.getText().toString().trim();
        if (recipients.isEmpty()) {
            Toast.makeText(this,"Enter one or more phone numbers first.",Toast.LENGTH_SHORT).show();
            return;
        }
        String bodyText = body == null ? "" : body.getText().toString();
        try {
            String normalized = recipients.replace(';', ',').replaceAll("\\s+", "");
            Uri target = Uri.parse("mmsto:" + normalized);
            Intent send = new Intent(Intent.ACTION_SENDTO,target);
            send.setDataAndType(target,"image/*");
            send.putExtra(Intent.EXTRA_STREAM,pendingMmsImage);
            send.putExtra(Intent.EXTRA_TEXT,bodyText);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(android.content.ClipData.newUri(getContentResolver(),"MMS picture",pendingMmsImage));
            startActivity(Intent.createChooser(send,"Send picture message"));
        } catch(Exception e) {
            Toast.makeText(this,"Couldn't open an MMS composer: "+e.getMessage(),Toast.LENGTH_LONG).show();
        }
    }

    private void sendSms() {
        if (!allowed(Manifest.permission.SEND_SMS)) { requestSmsPermissions(); return; }
        String destination = number.getText().toString().trim();
        String messageText = body.getText().toString();
        if (destination.isEmpty() || messageText.trim().isEmpty()) { status.setText("Enter a recipient and message first."); return; }
        if (destination.contains(",") || destination.contains(";")) {
            status.setText("Multiple recipients need a group MMS composer. Attach a photo to open a compatible messaging app.");
            return;
        }
        try {
            int smsSubId = selectedSmsSubscriptionId();
            if (smsSubId == android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID) { status.setText("Choose an active SIM before sending."); return; }
            long sentAt = System.currentTimeMillis();
            String key = "receipt_" + normalizeConversationAddress(destination) + "_" + Integer.toHexString(messageText.hashCode());
            SmsManager manager = SmsManager.getSmsManagerForSubscriptionId(smsSubId);
            java.util.ArrayList<String> parts = manager.divideMessage(messageText);
            java.util.ArrayList<PendingIntent> sentIntents = new java.util.ArrayList<>(), deliveryIntents = new java.util.ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                int deliveryFlags = flags;
                if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
                if (Build.VERSION.SDK_INT >= 31) deliveryFlags |= PendingIntent.FLAG_MUTABLE;
                else if (Build.VERSION.SDK_INT >= 23) deliveryFlags |= PendingIntent.FLAG_IMMUTABLE;
                Intent sentResult = new Intent(this, SmsStatusReceiver.class);
                sentResult.setAction("com.keebocs.simplemessages.beta.SMS_SENT");
                sentResult.putExtra("receipt_key", key);
                sentIntents.add(PendingIntent.getBroadcast(this, (int)(sentAt + i), sentResult, flags));
                Intent delivered = new Intent(this, SmsStatusReceiver.class);
                delivered.setAction("com.keebocs.simplemessages.beta.SMS_DELIVERED");
                delivered.putExtra("receipt_key", key);
                deliveryIntents.add(PendingIntent.getBroadcast(this, (int)(sentAt + 1000 + i), delivered, deliveryFlags));
            }
            if (parts.size() > 1) manager.sendMultipartTextMessage(destination, null, parts, sentIntents, deliveryIntents);
            else manager.sendTextMessage(destination, null, messageText, sentIntents.get(0), deliveryIntents.get(0));
            ContentValues sent = new ContentValues();
            sent.put(Telephony.Sms.ADDRESS, destination); sent.put(Telephony.Sms.BODY, messageText);
            sent.put(Telephony.Sms.DATE, sentAt); sent.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT);
            getContentResolver().insert(Telephony.Sms.Sent.CONTENT_URI, sent);
            status.setText(""); body.setText("");
            if (composingNew) showConversationScreen(destination);
            else loadConversation(destination);
            android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null && body.getWindowToken() != null) keyboard.hideSoftInputFromWindow(body.getWindowToken(), 0);
            body.clearFocus();
        } catch (Exception error) { status.setText("Could not submit SMS: " + error.getMessage()); }
    }
}