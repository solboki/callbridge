package org.callbridge.relay;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Fallback channel, handy to test the Android half on its own:
 *   devel-su appsupport-attach am broadcast -a org.callbridge.relay.POST \
 *       -n org.callbridge.relay/.CommandReceiver -e title "Test" -e text "Bonjour"
 */
public class CommandReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        RelayService.init(context);
        String key = intent.getStringExtra("key");
        if (key == null) {
            key = "broadcast";
        }
        if ("org.callbridge.relay.ACTION".equals(intent.getAction())) {
            // Trial: record which action came back, for the Sailfish side to read.
            try {
                java.io.File f = new java.io.File(RelayService.exchangeDir(),
                        "action-" + System.currentTimeMillis() + ".reply");
                java.io.FileOutputStream out = new java.io.FileOutputStream(f);
                out.write((key + "\t" + intent.getStringExtra("label")).getBytes("UTF-8"));
                out.close();
            } catch (Exception e) {
                android.util.Log.w(RelayService.TAG, "action: " + e);
            }
            return;
        }
        if ("org.callbridge.relay.CANCEL".equals(intent.getAction())) {
            Notifier.cancel(context, key);
            return;
        }
        String kind = intent.getStringExtra("kind");
        String title = intent.getStringExtra("title");
        String text = intent.getStringExtra("text");
        Notifier.post(context, key, kind == null ? "other" : kind,
                title == null ? "Callbridge" : title, text == null ? "" : text);
    }
}
