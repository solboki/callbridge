package org.callbridge.relay;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.util.Log;

import org.json.JSONObject;

/**
 * Transforme un événement venu de Sailfish OS en notification Android.
 * C'est cette notification que l'application compagnon de la montre
 * (Garmin Connect, par exemple) voit et transmet au poignet.
 */
final class Notifier {

    /** Événements plus vieux que cela ne sont pas affichés (en ms). */
    static final long MAX_AGE_MS = 90 * 1000L;

    private Notifier() { }

    /**
     * Vrai si Android laisse l'application publier des notifications.
     * Sous Android 13 et plus, elles sont bloquées tant que l'utilisateur ne
     * les a pas autorisées ; elles disparaissent alors sans aucun message.
     * (Méthode de l'API 24, appelée par réflexion.)
     */
    static boolean enabled(Context ctx) {
        try {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            Object r = NotificationManager.class.getMethod("areNotificationsEnabled").invoke(nm);
            return Boolean.TRUE.equals(r);
        } catch (Exception e) {
            return true;
        }
    }

    static int idFor(String key) {
        return 1000 + (key.hashCode() & 0x3fffffff) % 1000000;
    }

    /** Traite un événement JSON. Retourne vrai s'il a été appliqué. */
    static boolean handle(Context ctx, JSONObject ev) {
        long ts = ev.optLong("ts", 0);
        if (ts > 0 && System.currentTimeMillis() - ts > MAX_AGE_MS) {
            return false;
        }
        String action = ev.optString("action", "post");
        String key = ev.optString("key", "default");
        if ("cancel".equals(action)) {
            cancel(ctx, key);
        } else if ("command".equals(action)) {
            String cmd = ev.optString("command", "");
            if ("uninstall".equals(cmd)) {
                RelayService.requestUninstall(ctx);
            } else {
                RelayService.writeState(ctx);
            }
        } else {
            String kind = ev.optString("kind", "other");
            String title = ev.optString("title", "");
            String text = ev.optString("text", "");
            String number = ev.optString("number", "");
            if ("call".equals(kind) && ev.optString("name", "").length() == 0
                    && number.length() > 0) {
                String name = lookupName(ctx, number);
                if (name != null) {
                    title = name;
                    text = ev.optString("label", "Appel entrant") + " · " + number;
                }
            }
            post(ctx, key, kind, title, text, ev.optString("category", ""),
                    decodeIcon(ev.optString("icon_png", "")), ev.optString("icon_as", "large"), ev);
        }
        return true;
    }

    /**
     * Cherche le nom d'un numéro dans les contacts du conteneur Android
     * (copie des contacts Sailfish faite par AppSupport). Null si inconnu
     * ou si l'autorisation « Contacts » n'est pas accordée.
     */
    static String lookupName(Context ctx, String number) {
        if (ctx.checkCallingOrSelfPermission("android.permission.READ_CONTACTS")
                != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        Cursor c = null;
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number));
            c = ctx.getContentResolver().query(uri,
                    new String[] {ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                return name == null || name.length() == 0 ? null : name;
            }
        } catch (Exception e) {
            Log.w(RelayService.TAG, "contact lookup failed: " + e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return null;
    }

    /** Broadcast sent back to CommandReceiver when an action is chosen (on the watch, say). */
    static PendingIntent actionIntent(Context ctx, String key, String label) {
        Intent i = new Intent(ctx, CommandReceiver.class)
                .setAction("org.callbridge.relay.ACTION")
                .putExtra("key", key).putExtra("label", label);
        return PendingIntent.getBroadcast(ctx, (key + label).hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void cancel(Context ctx, String key) {
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.cancel(idFor(key));
    }

    static void post(Context ctx, String key, String kind, String title, String text) {
        post(ctx, key, kind, title, text, "", null, "", null);
    }

    /** PNG picture carried by the event in base64, or null. */
    static android.graphics.Bitmap decodeIcon(String b64) {
        if (b64 == null || b64.length() == 0 || b64.length() > 400000) {
            return null;
        }
        try {
            byte[] raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (Exception e) {
            Log.w(RelayService.TAG, "unreadable icon: " + e);
            return null;
        }
    }

    /**
     * The Android category decides which icon the watch shows: Garmin Connect
     * only sends an app's own icon for the apps it knows, and picks a generic
     * one from the category for the others (an envelope for "email", a
     * message bubble by default). The Sailfish service may name the category
     * itself; otherwise it follows the kind of event.
     */
    static void post(Context ctx, String key, String kind, String title, String text,
                     String category, android.graphics.Bitmap icon, String iconAs,
                     JSONObject ev) {
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);

        Intent open = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, open, 0);

        Notification.Builder b = new Notification.Builder(ctx)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                // Le téléphone sonne déjà via Sailfish : pas de son en double.
                .setDefaults(0)
                // High priority: Garmin Connect skips quieter notifications.
                // On the Sailfish side, AppSupport's denylist (installed by the
                // RPM in /etc/appsupport.conf.d/95-callbridge.conf) keeps them
                // from ringing or showing a banner.
                .setPriority(Notification.PRIORITY_HIGH)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE);

        if (category != null && category.length() > 0) {
            b.setCategory(category);
        } else if ("call".equals(kind) || "missed".equals(kind)) {
            b.setCategory(Notification.CATEGORY_CALL);
        } else if ("sms".equals(kind)) {
            b.setCategory(Notification.CATEGORY_MESSAGE);
        } else if ("other".equals(kind)) {
            b.setCategory(Notification.CATEGORY_EMAIL);
        }

        // Trial: where does the watch app take a picture from, if anywhere?
        if (icon != null) {
            if (iconAs.contains("large")) {
                b.setLargeIcon(icon);
            }
            if (iconAs.contains("small")) {
                b.setSmallIcon(android.graphics.drawable.Icon.createWithBitmap(icon));
            }
            if (iconAs.contains("picture")) {
                b.setStyle(new Notification.BigPictureStyle().bigPicture(icon)
                        .setSummaryText(text));
            }
        }

        // Trial: fields the Sailfish side may set freely, to find out what
        // makes the watch app treat a notification as an incoming call.
        if (ev != null) {
            try {
                JSONObject ex = ev.optJSONObject("extras");
                if (ex != null) {
                    android.os.Bundle bundle = new android.os.Bundle();
                    java.util.Iterator<String> it = ex.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        Object v = ex.get(k);
                        if (v instanceof Integer) {
                            bundle.putInt(k, (Integer) v);
                        } else if (v instanceof Boolean) {
                            bundle.putBoolean(k, (Boolean) v);
                        } else {
                            bundle.putString(k, String.valueOf(v));
                        }
                    }
                    b.addExtras(bundle);
                }
                org.json.JSONArray actions = ev.optJSONArray("actions");
                for (int i = 0; actions != null && i < actions.length(); i++) {
                    b.addAction(0, actions.getString(i), actionIntent(ctx, key, actions.getString(i)));
                }
                if (ev.optBoolean("ongoing", false)) {
                    b.setOngoing(true);
                }
                if (ev.optBoolean("fullscreen", false)) {
                    // A broadcast, so that nothing opens on the screen.
                    b.setFullScreenIntent(actionIntent(ctx, key, "fullscreen"), true);
                }
            } catch (Exception e) {
                Log.w(RelayService.TAG, "trial fields: " + e);
            }
        }

        try {
            nm.notify(idFor(key), b.build());
        } catch (Exception e) {
            Log.w(RelayService.TAG, "notification refused: " + e);
            RelayService.lastError = String.valueOf(e);
        }
    }
}
