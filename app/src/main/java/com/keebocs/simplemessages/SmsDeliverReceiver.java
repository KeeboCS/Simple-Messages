package com.keebocs.simplemessages;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContentValues;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.net.Uri;

public class SmsDeliverReceiver extends BroadcastReceiver {
 @Override public void onReceive(Context context, Intent intent) {
  if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(intent.getAction())) return;
  SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
  if (parts == null || parts.length == 0) return;
  String address = parts[0].getOriginatingAddress();
  StringBuilder body = new StringBuilder();
  for (SmsMessage part : parts) if (part != null) body.append(part.getMessageBody());
  ContentValues values = new ContentValues();
  values.put(Telephony.Sms.ADDRESS, address);
  values.put(Telephony.Sms.BODY, body.toString());
  values.put(Telephony.Sms.DATE, System.currentTimeMillis());
  values.put(Telephony.Sms.DATE_SENT, parts[0].getTimestampMillis());
  values.put(Telephony.Sms.READ, 0);
  values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX);
  context.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI, values);
  Intent refresh = new Intent("com.keebocs.simplemessages.NEW_SMS");
  refresh.setPackage(context.getPackageName());
  refresh.putExtra("address", address);
  context.sendBroadcast(refresh);
 }
}