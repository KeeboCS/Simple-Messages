package com.keebocs.simplemessages;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.util.Log;

/**
 * Placeholder required for SMS-role registration.
 * MMS decoding, downloading and presentation are not implemented in this beta yet.
 */
public class MmsDeliverReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(intent.getAction())) {
            Log.w("SimpleMessagesBeta", "MMS received but MMS handling is not implemented in this beta.");
        }
    }
}