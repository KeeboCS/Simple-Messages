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
    private TextView messages, status;
    private EditText number, body;
    private Spinner simSelector;
    private android.content.SharedPreferences appearance() { return getSharedPreferences("appearance", MODE_PRIVATE); }
    private static final int PICK_BACKGROUND = 301;
    private static final int PICK_FONT = 302;

    private java.util.ArrayList<SubscriptionInfo> activeSims = new java.util.ArrayList<>();
    private static final int REQUEST_DEFAULT_SMS = 100;
    private static final int REQUEST_SMS_PERMISSIONS = 101;

    private boolean allowed(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        buildScreen();
        handleComposeIntent(getIntent());
        requestDefaultSmsRole();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleComposeIntent(intent);
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        // Android 15 enforces edge-to-edge for apps targeting SDK 35.
        // Keep the composer and Send button clear of the system navigation bar
        // (and the keyboard) on devices using three-button navigation.
        root.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets systemInsets = windowInsets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                root.setPadding(24, 24 + systemInsets.top, 24,
                        24 + Math.max(systemInsets.bottom, 0));
            } else {
                root.setPadding(24, 24 + windowInsets.getSystemWindowInsetTop(),
                        24, 24 + windowInsets.getSystemWindowInsetBottom());
            }
            return windowInsets;
        });
        TextView title = new TextView(this);
        title.setText("Simple Messages Beta");
        title.setTextSize(24);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button settings = new Button(this);
        settings.setText("Settings");
        settings.setOnClickListener(v -> showSettings());
        header.addView(settings);
        root.addView(header);
        status = new TextView(this);
        root.addView(status);
        Button refresh = new Button(this);
        refresh.setText("Refresh messages");
        root.addView(refresh);
        refresh.setOnClickListener(v -> loadMessages());

        Button simSettings = new Button(this);
        simSettings.setText("SIM & SMS Settings");
        root.addView(simSettings);
        simSettings.setOnClickListener(v -> openSimSettings());
        ScrollView scroll = new ScrollView(this);
        messages = new TextView(this);
        messages.setTextIsSelectable(true);
        scroll.addView(messages);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        number = new EditText(this);
        number.setHint("Recipient phone number");
        number.setInputType(3);
        root.addView(number);
        body = new EditText(this);
        body.setHint("Text message");
        body.setMaxLines(4);
        root.addView(body);
        TextView simLabel = new TextView(this);
        simLabel.setText("Send from SIM");
        root.addView(simLabel);
        simSelector = new Spinner(this);
        root.addView(simSelector);
        refreshSimChoices();

        Button send = new Button(this);
        send.setText("Send SMS");
        root.addView(send);
        send.setOnClickListener(v -> sendSms());
        setContentView(root);
    }

    private void refreshSimChoices() {
        if (simSelector == null) return;
        if (Build.VERSION.SDK_INT < 22) return;
        if (!allowed(Manifest.permission.READ_PHONE_STATE)) {
            simSelector.setAdapter(new ArrayAdapter<>(this,
                    android.R.layout.simple_spinner_dropdown_item,
                    new String[] {"Allow phone permission to choose a SIM"}));
            return;
        }
        try {
            SubscriptionManager manager = getSystemService(SubscriptionManager.class);
            activeSims = new java.util.ArrayList<>();
            if (manager != null) {
                java.util.List<SubscriptionInfo> listed = manager.getActiveSubscriptionInfoList();
                if (listed != null) activeSims.addAll(listed);
            }
            java.util.ArrayList<String> labels = new java.util.ArrayList<>();
            for (SubscriptionInfo info : activeSims) {
                CharSequence name = info.getDisplayName();
                labels.add((name == null ? "SIM" : name.toString())
                        + " (slot " + (info.getSimSlotIndex() + 1) + ")");
            }
            if (labels.isEmpty()) labels.add("No active SIM found");
            simSelector.setAdapter(new ArrayAdapter<>(this,
                    android.R.layout.simple_spinner_dropdown_item, labels));
            int savedSubId = getPreferences(MODE_PRIVATE).getInt("sms_sub_id", -1);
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
                && simSelector.getSelectedItemPosition() < activeSims.size()) {
            int subId = activeSims.get(simSelector.getSelectedItemPosition()).getSubscriptionId();
            getPreferences(MODE_PRIVATE).edit().putInt("sms_sub_id", subId).apply();
            return subId;
        }
        return SmsManager.getDefaultSmsSubscriptionId();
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
        if (Intent.ACTION_SENDTO.equals(intent.getAction()) && body != null) {
            String text = intent.getStringExtra("sms_body");
            if (text != null) body.setText(text);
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
                || !allowed(Manifest.permission.READ_PHONE_STATE))) {
            requestPermissions(new String[] { Manifest.permission.READ_SMS,
                    Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS,
                    Manifest.permission.READ_PHONE_STATE }, REQUEST_SMS_PERMISSIONS);
        } else {
            loadMessages();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_DEFAULT_SMS) requestSmsPermissions();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == REQUEST_SMS_PERMISSIONS) { refreshSimChoices(); loadMessages(); }
    }

    @Override protected void onResume() {
        super.onResume();
        if (messages != null && allowed(Manifest.permission.READ_SMS)) loadMessages();
        if (simSelector != null) refreshSimChoices();
    }

    private void loadMessages() {
        if (!allowed(Manifest.permission.READ_SMS)) {
            status.setText("SMS read permission is required.");
            return;
        }
        try (Cursor cursor = getContentResolver().query(Telephony.Sms.CONTENT_URI,
                new String[] { "address", "body", "type", "date" }, null, null, "date DESC")) {
            StringBuilder output = new StringBuilder();
            int count = 0;
            if (cursor != null) while (count++ < 100 && cursor.moveToNext()) {
                output.append(cursor.getInt(2) == Telephony.Sms.MESSAGE_TYPE_SENT ? "To: " : "From: ")
                        .append(cursor.getString(0)).append("\n")
                        .append(cursor.getString(1)).append("\n\n");
            }
            messages.setText(output.length() == 0 ? "No SMS messages yet." : output.toString());
            status.setText("SMS inbox preview. MMS is not implemented in this beta build yet.");
        } catch (Exception error) {
            status.setText("Unable to read SMS messages: " + error.getMessage());
        }
    }

    private void sendSms() {
        if (!allowed(Manifest.permission.SEND_SMS)) { requestSmsPermissions(); return; }
        String destination = number.getText().toString().trim();
        String text = body.getText().toString();
        if (destination.isEmpty() || text.trim().isEmpty()) {
            status.setText("Enter a recipient and message first.");
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("Send SMS to " + destination + "? Carrier charges may apply.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Send", (dialog, which) -> {
                    try {
                        // On dual-SIM devices, explicitly use Android's selected
                        // default SMS subscription. A generic SmsManager can target
                        // an unset or unintended subscription and fail silently.
                        int smsSubId = selectedSmsSubscriptionId();
                        if (smsSubId == android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                            status.setText("No default SIM is selected for SMS. Open Android Settings > SIMs and choose your preferred SMS SIM, then try again.");
                            return;
                        }
                        SmsManager manager = SmsManager.getSmsManagerForSubscriptionId(smsSubId);
                        java.util.ArrayList<String> parts = manager.divideMessage(text);
                        if (parts.size() > 1) {
                            java.util.ArrayList<PendingIntent> sentIntents = new java.util.ArrayList<>();
                            for (int i = 0; i < parts.size(); i++) {
                                Intent sentResult = new Intent(this, SmsStatusReceiver.class);
                                sentResult.setAction("com.keebocs.simplemessages.beta.SMS_SENT");
                                sentResult.putExtra("part", i + 1);
                                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                                if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
                                sentIntents.add(PendingIntent.getBroadcast(this, 2000 + i, sentResult, flags));
                            }
                            manager.sendMultipartTextMessage(destination, null, parts, sentIntents, null);
                        } else {
                            Intent sentResult = new Intent(this, SmsStatusReceiver.class);
                            sentResult.setAction("com.keebocs.simplemessages.beta.SMS_SENT");
                            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
                            PendingIntent sentIntent = PendingIntent.getBroadcast(this, 2000, sentResult, flags);
                            manager.sendTextMessage(destination, null, text, sentIntent, null);
                        }
                        ContentValues sent = new ContentValues();
                        sent.put(Telephony.Sms.ADDRESS, destination);
                        sent.put(Telephony.Sms.BODY, text);
                        sent.put(Telephony.Sms.DATE, System.currentTimeMillis());
                        sent.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT);
                        getContentResolver().insert(Telephony.Sms.Sent.CONTENT_URI, sent);
                        status.setText("SMS submitted to Android. Waiting for carrier send confirmation...");
                        // Keep the sending status visible. loadMessages() also updates
                        // the status label, which previously hid the send result immediately.
                        body.setText("");
                    } catch (Exception error) {
                        status.setText("Could not submit SMS: " + error.getMessage());
                    }
                }).show();
    }
}