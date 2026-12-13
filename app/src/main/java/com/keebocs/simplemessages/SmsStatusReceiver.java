package com.keebocs.simplemessages;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsManager;
import android.widget.Toast;

public class SmsStatusReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        String receiptKey = intent.getStringExtra("receipt_key");
        if (receiptKey != null && action != null) {
            android.content.SharedPreferences prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE);
            if ("com.keebocs.simplemessages.beta.SMS_SENT".equals(action)) {
                if (getResultCode() == android.app.Activity.RESULT_OK) prefs.edit().putInt(receiptKey, Math.max(1, prefs.getInt(receiptKey, 0))).apply();
                else prefs.edit().putInt(receiptKey, -1).apply();
            } else if ("com.keebocs.simplemessages.beta.SMS_DELIVERED".equals(action) && getResultCode() == android.app.Activity.RESULT_OK) {
                prefs.edit().putInt(receiptKey, 2).apply();
            }
            // Notify the foreground app so the visible chat redraws the checkmarks immediately.
            Intent refresh = new Intent("com.keebocs.simplemessages.RECEIPT_UPDATED");
            refresh.setPackage(context.getPackageName());
            context.sendBroadcast(refresh);
            return;
        }
        if (!"com.keebocs.simplemessages.beta.SMS_SENT".equals(action)) return;
        String message;
        switch (getResultCode()) {
            case android.app.Activity.RESULT_OK:
                message = "Android/carrier accepted the SMS for sending. Delivery to the other phone is not confirmed.";
                break;
            case SmsManager.RESULT_ERROR_NO_SERVICE:
                message = "SMS not sent: no mobile network service.";
                break;
            case SmsManager.RESULT_ERROR_RADIO_OFF:
                message = "SMS not sent: mobile radio is off.";
                break;
            case SmsManager.RESULT_ERROR_NULL_PDU:
                message = "SMS not sent: Android could not create the message.";
                break;
            case SmsManager.RESULT_ERROR_GENERIC_FAILURE:
            default:
                message = "SMS send failed. Check mobile signal, SIM, and carrier SMS service.";
                break;
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show();
    }
}