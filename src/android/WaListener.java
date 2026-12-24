package com.mostafa.warsha;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

// بيقرا إشعارات الواتساب من جروب الفريق بس، ويحفظ الرسايل لحد ما البرنامج يفتح
public class WaListener extends NotificationListenerService {
    static final String PREFS = "wa_auto";
    private static final Object LOCK = new Object();
    private static final int MAX_SEEN = 600;
    static volatile boolean connected = false;

    // الاتصال بيقطع أحياناً بعد تحديث البرنامج أو توفير البطارية: نرجّعه، ونقرا الإشعارات اللي لسه ظاهرة
    @Override
    public void onListenerConnected() {
        connected = true;
        try {
            StatusBarNotification[] active = getActiveNotifications();
            VoiceBox.pending(getApplicationContext());
            if (active != null) for (StatusBarNotification sbn : active) handle(sbn, true);
        } catch (Exception ignored) { }
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        rebind(this);
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }

    static void rebind(Context c) {
        try { requestRebind(new ComponentName(c, WaListener.class)); } catch (Exception ignored) { }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) { handle(sbn, false); }

    // replay = إشعار قديم لسه ظاهر. من غير وقت إرسال مش هنعرف اتقرا قبل كده ولا لأ، فبنسيبه عشان ما يتكررش
    private void handle(StatusBarNotification sbn, boolean replay) {
        try {
            String pkg = sbn.getPackageName();
            if (!"com.whatsapp".equals(pkg) && !"com.whatsapp.w4b".equals(pkg)) return;
            SharedPreferences p = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            p.edit().putLong("any", sbn.getPostTime()).apply();
            Notification n = sbn.getNotification();
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            Bundle ex = n.extras;
            if (ex == null) return;

            String group = null;
            boolean isGroup = false;
            NotificationCompat.MessagingStyle ms = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n);
            if (ms != null) {
                isGroup = ms.isGroupConversation();
                CharSequence t = ms.getConversationTitle();
                if (t != null) group = t.toString();
            }
            if (group == null) {
                CharSequence ct = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
                if (ct != null) { group = ct.toString(); isGroup = true; }
            }
            if (group == null) {
                // الشكل القديم: العنوان «الجروب: الاسم»
                CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
                if (title != null && title.toString().contains(": ")) {
                    group = title.toString().substring(0, title.toString().indexOf(": "));
                    isGroup = true;
                }
            }
            if (group == null) return;
            group = cleanTitle(group);
            if (isGroup) rememberGroup(p, group);

            if (!p.getBoolean("enabled", false)) return;
            String wanted = p.getString("group", "");
            if (wanted.isEmpty() || !norm(group).equals(norm(wanted))) return;

            if (ms != null && ms.getMessages() != null && !ms.getMessages().isEmpty()) {
                List<NotificationCompat.MessagingStyle.Message> list = ms.getMessages();
                for (NotificationCompat.MessagingStyle.Message m : list) {
                    if (m.getText() == null) continue;
                    String sender = m.getPerson() != null && m.getPerson().getName() != null ? m.getPerson().getName().toString() : "";
                    if (replay && m.getTimestamp() <= 0) continue;
                    add(p, group, sender, m.getText().toString(), m.getTimestamp(), sbn.getPostTime());
                }
            } else if (!replay) {
                CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
                CharSequence text = ex.getCharSequence(Notification.EXTRA_TEXT);
                if (text == null) return;
                String sender = "";
                String body = text.toString();
                if (title != null && title.toString().contains(": ")) sender = title.toString().substring(title.toString().indexOf(": ") + 2);
                else if (body.contains(": ")) { sender = body.substring(0, body.indexOf(": ")); body = body.substring(body.indexOf(": ") + 2); }
                add(p, group, sender, body, 0, sbn.getPostTime());
            }
            MainActivity.notifyWa();
        } catch (Exception ignored) { }
    }

    static String cleanTitle(String t) {
        t = t.replaceAll("[\u200e\u200f\u202a-\u202e]", "").trim();
        return t.replaceAll("\\s*\\(\\s*[0-9٠-٩]+[^)]*\\)\\s*$", "").trim();
    }

    static String norm(String s) {
        return cleanTitle(s).replaceAll("[أإآ]", "ا").replace('ى', 'ي').replace('ة', 'ه').replaceAll("\\s+", " ").toLowerCase();
    }

    private static void rememberGroup(SharedPreferences p, String g) {
        synchronized (LOCK) {
            try {
                JSONArray a = new JSONArray(p.getString("groups", "[]"));
                JSONArray out = new JSONArray().put(g);
                for (int i = 0; i < a.length() && out.length() < 25; i++) if (!a.getString(i).equals(g)) out.put(a.getString(i));
                p.edit().putString("groups", out.toString()).apply();
            } catch (Exception ignored) { }
        }
    }

    // يمنع التكرار: نفس المرسل ونفس الكلام ونفس وقت الإرسال الأصلي.
    // لو الموبايل ما بعتش وقت الإرسال: نفس الكلام خلال دقيقتين.
    private void add(SharedPreferences p, String group, String sender, String text, long sent, long posted) {
        text = text.trim();
        if (text.isEmpty()) return;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            try {
                JSONArray seen = new JSONArray(p.getString("seen", "[]"));
                String base = sender + "|" + text;
                for (int i = 0; i < seen.length(); i++) {
                    JSONObject s = seen.getJSONObject(i);
                    if (!base.equals(s.optString("k"))) continue;
                    long st = s.optLong("sent", 0);
                    if (sent > 0 && st > 0) { if (st == sent) return; }
                    else if (Math.abs(now - s.optLong("at", 0)) < 120000) return;
                }
                seen.put(new JSONObject().put("k", base).put("sent", sent).put("at", now));
                JSONArray trimmed = new JSONArray();
                for (int i = Math.max(0, seen.length() - MAX_SEEN); i < seen.length(); i++) trimmed.put(seen.get(i));

                p.edit().putString("seen", trimmed.toString()).putLong("last", now).apply();
                if (isVoice(text)) VoiceBox.arrived(this, group, sender, sent > 0 ? sent : now, posted);
                else enqueue(p, group, sender, sent > 0 ? sent : now, new JSONObject().put("text", text));
            } catch (Exception ignored) { }
        }
    }

    private static void enqueue(SharedPreferences p, String group, String sender, long time, JSONObject o) throws Exception {
        JSONArray q = new JSONArray(p.getString("queue", "[]"));
        q.put(o.put("id", Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 46656), 36))
                .put("group", group).put("sender", sender).put("time", time));
        p.edit().putString("queue", q.toString()).apply();
    }

    // الواتساب بيكتب في إشعار الفويس: «🎤 رسالة صوتية (0:05)»
    static boolean isVoice(String text) {
        return text.startsWith("\uD83C\uDFA4") || text.matches("(?is)^(voice message|رسالة صوتية|رساله صوتيه)\\b.*") && text.length() < 40;
    }

    static void addVoice(Context c, String group, String sender, long time, String uri, String text, String error) {
        synchronized (LOCK) {
            try {
                enqueue(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE), group, sender, time,
                        new JSONObject().put("voice", true).put("uri", uri).put("text", text).put("error", error));
            } catch (Exception ignored) { }
        }
    }

    static String takeQueue(Context c) {
        synchronized (LOCK) {
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String q = p.getString("queue", "[]");
            p.edit().putString("queue", "[]").apply();
            return q;
        }
    }
}
