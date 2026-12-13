package com.keebocs.simplemessages;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;

public class RespondViaMessageService extends Service {
 @Override public int onStartCommand(Intent intent, int flags, int startId) {
  Uri data = intent == null ? null : intent.getData();
  Intent compose = new Intent(this, MainActivity.class);
  compose.setAction(Intent.ACTION_SENDTO);
  if (data != null) compose.setData(data);
  compose.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  startActivity(compose);
  stopSelf(startId);
  return START_NOT_STICKY;
 }
 @Override public IBinder onBind(Intent intent) { return null; }
}