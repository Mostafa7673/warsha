package com.mostafa.warsha;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// فويسات الواتساب: ملف القراية، وفولدر الفويس، وتحويل الصوت لكلام
class VoiceBox {
    // فرع voice-1 في نفس المستودع. متقسّم أجزاء عشان حد الحجم في GitHub
    private static final String MODEL_URL = "https://raw.githubusercontent.com/Mostafa7673/warsha/voice-1/";
    private static final String[][] PARTS = {
            {"tokens.txt", "207432", "21ab6cd6f8e45f78021764f2e904e66434ff3a82508463a7f0a218eada320899"},
            {"decoder.onnx.0", "48000000", "ac1af835dd04ff2be935346f0da133b762f0a4eb4a9e52f0b71a6a87a1165e18"},
            {"decoder.onnx.1", "16442041", "aa868410f384acc5de5a4cddbb057aac4c33c39a63c8cab923212a764ee0b39b"},
            {"encoder.onnx.0", "48000000", "573e9398e19b8ff02e4035699df64331bcad1dae5bce3eca2b0e3dd3ae195748"},
            {"encoder.onnx.1", "48000000", "3dcbd571be2d1707506775114c12a33959ab0b01b67bae1b27a3ddfe3b4a0498"},
            {"encoder.onnx.2", "48000000", "eda24fd4fab636dcb2e0c78e0fe7807f2f52c081a0f7bb102e49eaac04851138"},
            {"encoder.onnx.3", "48000000", "a46434e28784a6395ac99e44170c4485e733dacc29fbf81e02d9c17238a77528"},
            {"encoder.onnx.4", "41373848", "dfbcf8ecf928adc639b25148a7d0d2e6c5e01dc1885233e4de59c2155241958b"},
    };
    private static final int MAX_SECONDS = 300;
    private static final Object LOCK = new Object();
    private static final ExecutorService work = Executors.newSingleThreadExecutor();
    private static final ExecutorService net = Executors.newSingleThreadExecutor();
    private static volatile boolean downloading = false;
    private static volatile int percent = 0;
    private static MediaPlayer player;
    private static String playing = "";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("voice", Context.MODE_PRIVATE); }

    // ======================= ملف القراية =======================
    // بره النسخة الاحتياطية بتاعة أندرويد، عشان حجمه كبير وهيوقفها
    private static File dir(Context c) {
        File d = new File(c.getNoBackupFilesDir(), "voice-1");
        d.mkdirs();
        return d;
    }

    static boolean supported(Context c) {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
        return Build.SUPPORTED_64_BIT_ABIS.length > 0 && m.totalMem > 2600000000L;
    }

    private static String target(String part) { return part.replaceAll("\\.\\d$", ""); }

    private static long total(String target) {
        long n = 0;
        for (String[] f : PARTS) if (target == null || target(f[0]).equals(target)) n += Long.parseLong(f[1]);
        return n;
    }

    static boolean ready(Context c) {
        for (String[] f : PARTS) if (new File(dir(c), target(f[0])).length() != total(target(f[0]))) return false;
        return true;
    }

    static void download(Context context) {
        Context c = context.getApplicationContext();
        if (downloading) return;
        downloading = true;
        percent = 0;
        net.execute(() -> {
            String error = "";
            try {
                long total = total(null), done = 0;
                long have = 0;
                File[] now = dir(c).listFiles();
                if (now != null) for (File f : now) have += f.length();
                if (dir(c).getUsableSpace() < total - have + 100000000L) throw new Exception("no_space");
                long joined = 0;
                for (String[] f : PARTS) {
                    String name = target(f[0]);
                    if (f[0].equals(name) || f[0].endsWith(".0")) joined = 0;
                    long size = Long.parseLong(f[1]);
                    File whole = new File(dir(c), name), building = new File(dir(c), name + ".new");
                    // الجزء ده متركّب قبل كده؟
                    if (whole.length() != total(name) && building.length() < joined + size) {
                        File part = fetch(c, f[0], size, f[2], done, total);
                        try (java.io.RandomAccessFile o = new java.io.RandomAccessFile(building, "rw"); InputStream in = new FileInputStream(part)) {
                            o.setLength(joined);
                            o.seek(joined);
                            byte[] b = new byte[65536];
                            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                        }
                        part.delete();
                    }
                    joined += size;
                    done += size;
                    if (joined == total(name) && whole.length() != joined && !building.renameTo(whole)) throw new Exception("rename");
                }
            } catch (UnknownHostException e) { error = "no_network"; }
            catch (Exception e) { error = String.valueOf(e.getMessage()); }
            downloading = false;
            event("{\"type\":\"model\",\"ok\":" + error.isEmpty() + ",\"error\":" + JSONObject.quote(error) + "}");
            if (error.isEmpty()) pending(c);
        });
    }

    // لو النت قطع بيكمّل من مكان ما وقف
    private static File fetch(Context c, String name, long size, String sha, long before, long total) throws Exception {
        File part = new File(dir(c), name + ".part");
        if (part.length() > size) part.delete();
        if (part.length() < size) {
            HttpURLConnection h = (HttpURLConnection) new URL(MODEL_URL + name).openConnection();
            h.setConnectTimeout(20000);
            h.setReadTimeout(30000);
            h.setRequestProperty("Accept-Encoding", "identity");
            long have = part.length();
            if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
            int code = h.getResponseCode();
            if (code != 200 && code != 206) throw new Exception("http " + code);
            if (code == 200) have = 0;
            try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(part, have > 0)) {
                byte[] b = new byte[65536];
                for (int n; (n = in.read(b)) > 0; ) {
                    o.write(b, 0, n);
                    have += n;
                    int p = (int) ((before + have) * 100 / total);
                    if (p != percent) { percent = p; event("{\"type\":\"progress\",\"percent\":" + p + "}"); }
                }
            } finally { h.disconnect(); }
        }
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(part)) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte x : d.digest()) hex.append(String.format("%02x", x));
        if (!hex.toString().equals(sha)) { part.delete(); throw new Exception("bad_file"); }
        return part;
    }

    static String status(Context c) {
        try {
            return new JSONObject().put("supported", supported(c)).put("model", ready(c)).put("downloading", downloading).put("percent", percent)
                    .put("folder", folder(c) != null).put("auto", auto(c)).put("playing", playing).toString();
        } catch (Exception e) { return "{}"; }
    }

    static boolean auto(Context c) { return prefs(c).getBoolean("auto", true); }

    private static void event(String json) { MainActivity.voiceEvent(json); }

    // ======================= فولدر الفويس =======================
    static Uri startFolder(Context c) {
        String p = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes";
        if (!installed(c, "com.whatsapp") && installed(c, "com.whatsapp.w4b"))
            p = "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Voice Notes";
        else if (Build.VERSION.SDK_INT < 30 && !new File("/sdcard/Android/media/com.whatsapp").exists())
            p = "WhatsApp/Media/WhatsApp Voice Notes";
        return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + p);
    }

    private static boolean installed(Context c, String pkg) {
        try { c.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
    }

    private static Uri folder(Context c) {
        String s = prefs(c).getString("folder", "");
        if (s.isEmpty()) return null;
        Uri u = Uri.parse(s);
        for (android.content.UriPermission p : c.getContentResolver().getPersistedUriPermissions()) if (p.getUri().equals(u) && p.isReadPermission()) return u;
        return null;
    }

    private static class Doc { String id, name; boolean dir; long time, size; }

    private static List<Doc> children(Context c, Uri tree, String id) {
        List<Doc> out = new ArrayList<>();
        String[] cols = {"document_id", "_display_name", "mime_type", "last_modified", "_size"};
        try (Cursor q = c.getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)) {
            while (q != null && q.moveToNext()) {
                Doc d = new Doc();
                d.id = q.getString(0);
                d.name = String.valueOf(q.getString(1));
                d.dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(q.getString(2));
                d.time = q.getLong(3);
                d.size = q.getLong(4);
                out.add(d);
            }
        } catch (Exception ignored) { }
        return out;
    }

    // الواتساب بيحط فويسات كل أسبوع في فولدر لوحده (202652): بنبص في آخر 3
    private static List<Doc> voices(Context c, Uri tree) {
        List<Doc> out = new ArrayList<>();
        walk(c, tree, DocumentsContract.getTreeDocumentId(tree), 0, out);
        out.sort((a, b) -> a.time != b.time ? Long.compare(b.time, a.time) : b.name.compareTo(a.name));
        return out;
    }

    private static void walk(Context c, Uri tree, String id, int depth, List<Doc> out) {
        List<Doc> weeks = new ArrayList<>(), other = new ArrayList<>();
        for (Doc d : children(c, tree, id)) {
            if (d.dir) { if (d.name.matches("\\d{6}")) weeks.add(d); else if (d.name.matches("(?i).*(voice notes|whatsapp|media).*")) other.add(d); }
            else if (d.size > 0 && d.name.matches("(?i)(ptt|aud|whatsapp).*\\.(opus|ogg|m4a|aac|mp3|amr)")) out.add(d);
        }
        weeks.sort((a, b) -> b.name.compareTo(a.name));
        for (int i = 0; i < Math.min(3, weeks.size()); i++) walk(c, tree, weeks.get(i).id, depth + 1, out);
        if (weeks.isEmpty() && depth < 4) for (Doc d : other) walk(c, tree, d.id, depth + 1, out);
    }

    static String setFolder(Context c, Uri tree) {
        c.getContentResolver().takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        prefs(c).edit().putString("folder", tree.toString()).apply();
        boolean found = !voices(c, tree).isEmpty();
        pending(c.getApplicationContext());
        return "{\"type\":\"folder\",\"ok\":true,\"found\":" + found + "}";
    }

    static String list(Context c) {
        JSONArray a = new JSONArray();
        Uri tree = folder(c);
        if (tree != null) try {
            List<Doc> all = voices(c, tree);
            for (int i = 0; i < Math.min(15, all.size()); i++) {
                Doc d = all.get(i);
                a.put(new JSONObject().put("uri", DocumentsContract.buildDocumentUriUsingTree(tree, d.id).toString()).put("time", d.time).put("size", d.size));
            }
        } catch (Exception ignored) { }
        return a.toString();
    }

    // فويس اتبعت من «مشاركة»: بنحتفظ بنسخة عشان يتسمع ويتقرا بعدين
    static String keep(Context c, Uri u) {
        File d = new File(c.getNoBackupFilesDir(), "voice-in");
        d.mkdirs();
        File[] old = d.listFiles();
        if (old != null && old.length > 30) { Arrays.sort(old); for (int i = 0; i < old.length - 30; i++) old[i].delete(); }
        File f = new File(d, System.currentTimeMillis() + ".ogg");
        try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(f)) {
            byte[] b = new byte[65536];
            long all = 0;
            for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); if ((all += n) > 40000000L) throw new Exception("big"); }
            return Uri.fromFile(f).toString();
        } catch (Exception e) { f.delete(); return ""; }
    }

    // ======================= القراية =======================
    static void read(Context context, String uri) {
        Context c = context.getApplicationContext();
        work.execute(() -> {
            JSONObject o = new JSONObject();
            try {
                o.put("type", "text").put("uri", uri);
                o.put("text", transcribe(c, Uri.parse(uri))).put("ok", true);
            } catch (Throwable e) {
                try { o.put("ok", false).put("error", e instanceof OutOfMemoryError ? "memory" : String.valueOf(e.getMessage())); } catch (Exception ignored) { }
            }
            event(o.toString());
        });
    }

    private static String transcribe(Context c, Uri u) throws Exception {
        if (!ready(c)) throw new Exception("no_model");
        return new VoiceCore(dir(c)).transcribe(pcm(c, u));
    }

    private static float[] pcm(Context c, Uri u) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(c, u, null);
            MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount() && f == null; i++) {
                MediaFormat t = ex.getTrackFormat(i);
                if (String.valueOf(t.getString(MediaFormat.KEY_MIME)).startsWith("audio/")) { f = t; ex.selectTrack(i); }
            }
            if (f == null) throw new Exception("not_audio");
            codec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            codec.configure(f, null, null, 0);
            codec.start();
            int rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), n = 0;
            float[] out = new float[rate * 30];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean fed = false, end = false;
            long limit = System.currentTimeMillis() + 60000;
            while (!end) {
                if (System.currentTimeMillis() > limit) throw new Exception("slow_audio");
                if (!fed) {
                    int i = codec.dequeueInputBuffer(5000);
                    if (i >= 0) {
                        int size = ex.readSampleData(codec.getInputBuffer(i), 0);
                        if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; }
                        else { codec.queueInputBuffer(i, 0, size, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int i = codec.dequeueOutputBuffer(info, 5000);
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat o = codec.getOutputFormat();
                    rate = o.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    ch = o.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (i >= 0) {
                    ByteBuffer b = codec.getOutputBuffer(i);
                    b.position(info.offset).limit(info.offset + info.size);
                    ShortBuffer s = b.order(ByteOrder.nativeOrder()).asShortBuffer();
                    int frames = s.remaining() / ch;
                    if (n + frames > out.length) out = Arrays.copyOf(out, Math.max(out.length * 2, n + frames));
                    for (int k = 0; k < frames; k++) {
                        float v = 0;
                        for (int j = 0; j < ch; j++) v += s.get();
                        out[n++] = v / ch / 32768f;
                    }
                    codec.releaseOutputBuffer(i, false);
                    end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || n > rate * MAX_SECONDS;
                }
            }
            return VoiceCore.resample(Arrays.copyOf(out, Math.min(n, rate * MAX_SECONDS)), rate);
        } finally {
            if (codec != null) try { codec.stop(); codec.release(); } catch (Exception ignored) { }
            ex.release();
        }
    }

    // ======================= الأوتوماتيك =======================
    // الإشعار بيقول إن فيه فويس وصل، من غير الصوت. فبنسجّله هنا، وندوّر على ملفه في الفولدر.
    static void arrived(Context c, String group, String sender, long sent, long posted) {
        synchronized (LOCK) {
            try {
                JSONArray a = new JSONArray(prefs(c).getString("wait", "[]"));
                a.put(new JSONObject().put("group", group).put("sender", sender).put("sent", sent).put("posted", posted));
                prefs(c).edit().putString("wait", a.toString()).commit();
            } catch (Exception ignored) { }
        }
        pending(c.getApplicationContext());
    }

    static void pending(Context c) { work.execute(() -> { while (next(c)) { } }); }

    private static boolean next(Context c) {
        JSONObject w;
        synchronized (LOCK) {
            try {
                JSONArray a = new JSONArray(prefs(c).getString("wait", "[]"));
                if (a.length() == 0) return false;
                w = a.getJSONObject(0);
            } catch (Exception e) { return false; }
        }
        String uri = "", text = "", error = "";
        try {
            // لو البرنامج اتقفل في نص الفويس مرتين يبقى فيه مشكلة في الفويس ده: ما نعلّقش عليه
            int tries = w.optInt("tries", 0);
            tries(c, w, tries + 1);
            uri = find(c, w.getLong("posted"));
            if (tries >= 2) error = "memory";
            else if (folder(c) == null) error = "no_folder";
            else if (uri.isEmpty()) error = "no_file";
            else if (!ready(c)) error = "no_model";
            else if (!auto(c)) error = "manual";
            else text = transcribe(c, Uri.parse(uri));
        } catch (Throwable e) { error = e instanceof OutOfMemoryError ? "memory" : String.valueOf(e.getMessage()); }
        WaListener.addVoice(c, w.optString("group"), w.optString("sender"), w.optLong("sent"), uri, text, error);
        synchronized (LOCK) {
            try {
                JSONArray a = new JSONArray(prefs(c).getString("wait", "[]"));
                a.remove(0);
                prefs(c).edit().putString("wait", a.toString()).commit();
            } catch (Exception e) { return false; }
        }
        MainActivity.notifyWa();
        return true;
    }

    private static void tries(Context c, JSONObject w, int n) throws Exception {
        synchronized (LOCK) {
            JSONArray a = new JSONArray(prefs(c).getString("wait", "[]"));
            a.getJSONObject(0).put("tries", n);
            prefs(c).edit().putString("wait", a.toString()).commit();
        }
    }

    // أقرب فويس لوقت الإشعار وما اتاخدش قبل كده. الواتساب ممكن ياخد شوية ثواني لحد ما ينزّله
    private static String find(Context c, long posted) throws Exception {
        Uri tree = folder(c);
        if (tree == null) return "";
        JSONArray used = new JSONArray(prefs(c).getString("used", "[]"));
        for (int t = 0; ; t++) {
            Doc best = null;
            for (Doc d : voices(c, tree)) {
                if (d.time < posted - 60000 || d.time > posted + 300000 || used.toString().contains(JSONObject.quote(d.id))) continue;
                if (best == null || Math.abs(d.time - posted) < Math.abs(best.time - posted)) best = d;
            }
            if (best != null) {
                used.put(best.id);
                while (used.length() > 100) used.remove(0);
                prefs(c).edit().putString("used", used.toString()).apply();
                Thread.sleep(700);
                return DocumentsContract.buildDocumentUriUsingTree(tree, best.id).toString();
            }
            if (t >= 15 || System.currentTimeMillis() - posted > 300000) return "";
            Thread.sleep(2000);
        }
    }

    // ======================= السماع =======================
    static synchronized void play(Context c, String uri) {
        boolean same = uri.equals(playing);
        stop();
        if (same) { event("{\"type\":\"play\",\"uri\":\"\"}"); return; }
        try {
            player = new MediaPlayer();
            player.setDataSource(c, Uri.parse(uri));
            player.setOnCompletionListener(m -> { stop(); event("{\"type\":\"play\",\"uri\":\"\"}"); });
            player.prepare();
            player.start();
            playing = uri;
            event("{\"type\":\"play\",\"uri\":" + JSONObject.quote(uri) + "}");
        } catch (Exception e) {
            stop();
            event("{\"type\":\"play\",\"uri\":\"\",\"error\":true}");
        }
    }

    static synchronized void stop() {
        if (player != null) { try { player.release(); } catch (Exception ignored) { } player = null; }
        playing = "";
    }
}
