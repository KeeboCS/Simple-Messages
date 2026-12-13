package com.keebocs.simplemessages;
import android.app.*; import android.os.*; import android.content.*; import android.content.pm.PackageManager; import android.database.Cursor; import android.provider.Telephony; import android.telephony.SmsManager; import android.view.*; import android.widget.*; import android.Manifest;
public class MainActivity extends Activity {
 TextView messages,status; EditText number,body; BroadcastReceiver receiver;
 boolean allowed(String p){return checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}
 @Override public void onCreate(Bundle b){super.onCreate(b);
 LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(24,24,24,24);
 root.setOnApplyWindowInsetsListener((v,i)->{v.setPadding(24,24+i.getSystemWindowInsetTop(),24,24+i.getSystemWindowInsetBottom());return i;});
 TextView title=new TextView(this);title.setText("Simple Messages Beta");title.setTextSize(24);root.addView(title);
 status=new TextView(this);root.addView(status);
 Button refresh=new Button(this);refresh.setText("Refresh messages");root.addView(refresh);refresh.setOnClickListener(v->permissions());
 ScrollView scroll=new ScrollView(this);messages=new TextView(this);messages.setTextIsSelectable(true);scroll.addView(messages);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
 number=new EditText(this);number.setHint("Recipient phone number");number.setInputType(3);root.addView(number);
 body=new EditText(this);body.setHint("Text message");body.setMaxLines(4);root.addView(body);
 Button send=new Button(this);send.setText("Send SMS");root.addView(send);send.setOnClickListener(v->send());setContentView(root);
 receiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){new Handler(Looper.getMainLooper()).postDelayed(()->load(),1000);}};
 IntentFilter filter=new IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION);
 if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED);else registerReceiver(receiver,filter);
 permissions();}
 void permissions(){if(!allowed(Manifest.permission.READ_SMS)||!allowed(Manifest.permission.RECEIVE_SMS)||!allowed(Manifest.permission.SEND_SMS))requestPermissions(new String[]{Manifest.permission.READ_SMS,Manifest.permission.RECEIVE_SMS,Manifest.permission.SEND_SMS},1);else load();}
 @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);load();}
 @Override public void onResume(){super.onResume();if(messages!=null)load();}
 void load(){if(!allowed(Manifest.permission.READ_SMS)){status.setText("SMS read permission required");return;}try(Cursor c=getContentResolver().query(Telephony.Sms.CONTENT_URI,new String[]{"address","body","type"},null,null,"date DESC")){StringBuilder s=new StringBuilder();int n=0;if(c!=null)while(n++<100&&c.moveToNext()){s.append(c.getInt(2)==2?"To: ":"From: ").append(c.getString(0)).append("\n").append(c.getString(1)).append("\n\n");}messages.setText(s.length()==0?"No SMS messages":s.toString());status.setText("SMS preview • MMS not supported yet");}catch(Exception e){status.setText("Unable to read SMS");}}
 void send(){if(!allowed(Manifest.permission.SEND_SMS)){permissions();return;}String dest=number.getText().toString().trim(),msg=body.getText().toString();if(dest.isEmpty()||msg.trim().isEmpty()){status.setText("Enter recipient and message");return;}new AlertDialog.Builder(this).setMessage("Send SMS to "+dest+"? Carrier charges may apply.").setNegativeButton("Cancel",null).setPositiveButton("Send",(d,w)->{try{SmsManager m=SmsManager.getDefault();java.util.ArrayList<String> parts=m.divideMessage(msg);if(parts.size()>1)m.sendMultipartTextMessage(dest,null,parts,null,null);else m.sendTextMessage(dest,null,msg,null,null);status.setText("Submitted to Android for sending; delivery not confirmed");body.setText("");}catch(Exception e){status.setText("Unable to submit SMS");}}).show();}
 @Override protected void onDestroy(){if(receiver!=null)unregisterReceiver(receiver);super.onDestroy();}
}