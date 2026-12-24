package com.mostafa.warsha;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.content.ComponentName;
import android.content.SharedPreferences;
import java.lang.ref.WeakReference;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.ContactsContract;
import android.provider.DocumentsContract;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.common.api.Scope;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

public class MainActivity extends Activity {
    private static final int PICK_FILE = 1;
    private static final int PICK_VOICE_FOLDER = 77;
    private static final int PICK_CONTACT = 2;
    private static final int PERM_CONTACTS = 3;
    private static final int DRIVE_AUTH = 4;
    private static final String DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file";
    private static final String FOLDER_NAME = "نسخ الورشة";
    private static final int KEEP_BACKUPS = 30;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private String driveToken = null;
    private DriveTask pendingDrive = null;

    private interface DriveTask { void run(String token) throws Exception; }

    private static volatile WeakReference<MainActivity> current = new WeakReference<>(null);

    // الخدمة بتنادي دي لما رسالة جديدة توصل من الجروب
    static void notifyWa() {
        MainActivity a = current.get();
        if (a != null) a.pullWa();
    }

    static void voiceEvent(String json) {
        MainActivity a = current.get();
        if (a != null) a.runOnUiThread(() -> { if (a.web != null && a.pageReady) a.web.evaluateJavascript("window.onVoiceEvent && window.onVoiceEvent(" + json + ")", null); });
    }

    void pullWa() {
        runOnUiThread(() -> { if (web != null && pageReady) web.evaluateJavascript("window.waAutoPull && window.waAutoPull()", null); });
    }

    @Override
    protected void onResume() {
        super.onResume();
        current = new WeakReference<>(this);
        if (listenerEnabled() && !WaListener.connected) WaListener.rebind(this);
        pullWa();
        VoiceBox.pending(getApplicationContext());
        if (web != null && pageReady) web.evaluateJavascript("window.waAutoRefresh && window.waAutoRefresh()", null);
    }

    @Override
    protected void onDestroy() {
        if (current.get() == this) current = new WeakReference<>(null);
        super.onDestroy();
    }

    private boolean listenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(new ComponentName(this, WaListener.class).flattenToString());
    }
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private String contactTarget = "";
    private String pendingShared = null;
    private String pendingVoice = null;
    private boolean pageReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#0F172A"));
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setTextZoom(100);

        web.addJavascriptInterface(new Bridge(), "AndroidApp");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return openExternal(request.getUrl());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                deliverShared();
                pullWa();
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(i, "اختار ملف النسخة الاحتياطية"), PICK_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("تمام", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.confirm())
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("أيوه", (d, w) -> result.confirm())
                        .setNegativeButton("لأ", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, final JsPromptResult result) {
                final EditText input = new EditText(MainActivity.this);
                if (defaultValue != null) input.setText(defaultValue);
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setView(input)
                        .setPositiveButton("تمام", (d, w) -> result.confirm(input.getText().toString()))
                        .setNegativeButton("إلغاء", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }
        });

        readShared(getIntent());
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readShared(intent);
        deliverShared();
    }

    private void readShared(Intent intent) {
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri voice = String.valueOf(intent.getType()).startsWith("audio/") ? (Uri) intent.getParcelableExtra(Intent.EXTRA_STREAM) : null;
            if (voice != null) {
                String kept = VoiceBox.keep(this, voice);
                if (kept.isEmpty()) Toast.makeText(this, "الفويس ده مش راضي يتفتح", Toast.LENGTH_LONG).show();
                else pendingVoice = kept;
                return;
            }
            String t = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && !t.trim().isEmpty()) pendingShared = t;
        }
    }

    private void deliverShared() {
        if (pageReady && pendingVoice != null) {
            web.evaluateJavascript("window.receiveSharedVoice && window.receiveSharedVoice(" + JSONObject.quote(pendingVoice) + ")", null);
            pendingVoice = null;
        }
        if (!pageReady || pendingShared == null) return;
        String t = pendingShared;
        pendingShared = null;
        web.evaluateJavascript("window.receiveSharedText && window.receiveSharedText(" + JSONObject.quote(t) + ")", null);
    }

    private boolean openExternal(Uri uri) {
        if (uri == null || "file".equals(uri.getScheme())) return false;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, uri);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "مش لاقي تطبيق يفتح الرابط ده", Toast.LENGTH_SHORT).show();
        }
        return true;
    }

    private boolean hasContactsPermission() {
        return checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERM_CONTACTS) {
            boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            web.evaluateJavascript("window.onContactsPermission && window.onContactsPermission(" + ok + ")", null);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_VOICE_FOLDER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                io.execute(() -> {
                    try { voiceEvent(VoiceBox.setFolder(this, tree)); }
                    catch (Exception e) { voiceEvent("{\"type\":\"folder\",\"ok\":false}"); }
                });
            }
            return;
        }
        if (requestCode == PICK_FILE && fileCallback != null) {
            Uri[] res = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                res = new Uri[]{data.getData()};
            }
            fileCallback.onReceiveValue(res);
            fileCallback = null;
        } else if (requestCode == DRIVE_AUTH) {
            DriveTask task = pendingDrive;
            pendingDrive = null;
            if (resultCode != RESULT_OK || data == null) { driveEvent("{\"type\":\"error\",\"error\":\"cancelled\"}"); return; }
            try {
                AuthorizationResult r = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
                driveToken = r.getAccessToken();
                if (task != null && driveToken != null) runDrive(task, driveToken);
            } catch (Exception e) {
                driveEvent("{\"type\":\"error\",\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
            }
        } else if (requestCode == PICK_CONTACT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            String name = "", number = "";
            try (Cursor c = getContentResolver().query(data.getData(),
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    name = c.getString(0);
                    number = c.getString(1);
                }
            } catch (Exception e) { }
            web.evaluateJavascript("window.onContactPicked && window.onContactPicked(" + JSONObject.quote(contactTarget) + ","
                    + JSONObject.quote(name == null ? "" : name) + "," + JSONObject.quote(number == null ? "" : number) + ")", null);
        }
    }

    @Override
    public void onBackPressed() {
        if (web == null || !pageReady) { super.onBackPressed(); return; }
        web.evaluateJavascript("!!(window.onAndroidBack && window.onAndroidBack())", handled -> {
            if (!"true".equals(handled)) MainActivity.super.onBackPressed();
        });
    }

    // ======================= جوجل درايف =======================
    private void driveEvent(final String json) {
        runOnUiThread(() -> web.evaluateJavascript("window.onDriveEvent && window.onDriveEvent(" + json + ")", null));
    }

    private boolean hasPlayServices() {
        return GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) == ConnectionResult.SUCCESS;
    }

    // ياخد تصريح الدخول لدرايف. لو محتاج المستخدم يختار حساب وinteractive=false بيرجّع needs_login
    private void withDrive(final boolean interactive, final String failType, final DriveTask task) {
        runOnUiThread(() -> {
            if (!hasPlayServices()) { driveEvent("{\"type\":\"" + failType + "\",\"ok\":false,\"error\":\"no_play_services\",\"interactive\":" + interactive + "}"); return; }
            AuthorizationRequest req = AuthorizationRequest.builder()
                    .setRequestedScopes(Collections.singletonList(new Scope(DRIVE_SCOPE))).build();
            Identity.getAuthorizationClient(this).authorize(req)
                    .addOnSuccessListener(result -> {
                        if (result.hasResolution()) {
                            if (!interactive) { driveEvent("{\"type\":\"" + failType + "\",\"ok\":false,\"error\":\"needs_login\",\"interactive\":false}"); return; }
                            try {
                                pendingDrive = task;
                                startIntentSenderForResult(result.getPendingIntent().getIntentSender(), DRIVE_AUTH, null, 0, 0, 0);
                            } catch (Exception e) {
                                pendingDrive = null;
                                driveEvent("{\"type\":\"error\",\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}");
                            }
                        } else {
                            driveToken = result.getAccessToken();
                            runDrive(task, driveToken);
                        }
                    })
                    .addOnFailureListener(e -> driveEvent("{\"type\":\"" + failType + "\",\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + ",\"interactive\":" + interactive + "}"));
        });
    }

    private void runDrive(final DriveTask task, final String token) {
        io.execute(() -> {
            try { task.run(token); }
            catch (UnknownHostException e) { driveEvent("{\"type\":\"error\",\"error\":\"no_network\"}"); }
            catch (Exception e) { driveEvent("{\"type\":\"error\",\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}"); }
        });
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    private static String http(String method, String url, String token, String contentType, byte[] body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if ("PATCH".equals(method)) { c.setRequestMethod("POST"); c.setRequestProperty("X-HTTP-Method-Override", "PATCH"); }
        else c.setRequestMethod(method);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", contentType);
            OutputStream os = c.getOutputStream();
            os.write(body);
            os.close();
        }
        int code = c.getResponseCode();
        String res = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code == 401) throw new Exception("needs_login");
        if (code >= 400) throw new Exception("HTTP " + code + " " + res);
        return res;
    }

    private static String q(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static String folderId(String token) throws Exception {
        String query = "name = '" + FOLDER_NAME + "' and mimeType = 'application/vnd.google-apps.folder' and trashed = false";
        JSONObject r = new JSONObject(http("GET", "https://www.googleapis.com/drive/v3/files?q=" + q(query) + "&fields=files(id)&spaces=drive", token, null, null));
        JSONArray f = r.optJSONArray("files");
        if (f != null && f.length() > 0) return f.getJSONObject(0).getString("id");
        JSONObject meta = new JSONObject();
        meta.put("name", FOLDER_NAME);
        meta.put("mimeType", "application/vnd.google-apps.folder");
        JSONObject created = new JSONObject(http("POST", "https://www.googleapis.com/drive/v3/files?fields=id", token,
                "application/json; charset=UTF-8", meta.toString().getBytes(StandardCharsets.UTF_8)));
        return created.getString("id");
    }

    private static JSONArray listBackups(String token, String folder) throws Exception {
        String query = "'" + folder + "' in parents and trashed = false";
        JSONObject r = new JSONObject(http("GET", "https://www.googleapis.com/drive/v3/files?q=" + q(query)
                + "&orderBy=modifiedTime%20desc&pageSize=100&fields=files(id,name,modifiedTime,size)&spaces=drive", token, null, null));
        JSONArray f = r.optJSONArray("files");
        return f == null ? new JSONArray() : f;
    }

    private static String email(String token) {
        try {
            JSONObject r = new JSONObject(http("GET", "https://www.googleapis.com/drive/v3/about?fields=user(emailAddress)", token, null, null));
            return r.getJSONObject("user").optString("emailAddress", "");
        } catch (Exception e) { return ""; }
    }

    private static void uploadBackup(String token, String json, String name) throws Exception {
        String folder = folderId(token);
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        JSONArray files = listBackups(token, folder);
        String existing = null;
        for (int i = 0; i < files.length(); i++) {
            if (name.equals(files.getJSONObject(i).optString("name"))) { existing = files.getJSONObject(i).getString("id"); break; }
        }
        if (existing != null) {
            http("PATCH", "https://www.googleapis.com/upload/drive/v3/files/" + existing + "?uploadType=media", token, "application/json", data);
        } else {
            String b = "warsha" + System.currentTimeMillis();
            JSONObject meta = new JSONObject();
            meta.put("name", name);
            meta.put("mimeType", "application/json");
            meta.put("parents", new JSONArray().put(folder));
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(("--" + b + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" + meta + "\r\n--" + b + "\r\nContent-Type: application/json\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(data);
            body.write(("\r\n--" + b + "--").getBytes(StandardCharsets.UTF_8));
            http("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id", token, "multipart/related; boundary=" + b, body.toByteArray());
            // نسيب آخر 30 نسخة بس
            JSONArray all = listBackups(token, folder);
            for (int i = KEEP_BACKUPS; i < all.length(); i++) {
                try { http("DELETE", "https://www.googleapis.com/drive/v3/files/" + all.getJSONObject(i).getString("id"), token, null, null); } catch (Exception ignored) { }
            }
        }
    }

    private class Bridge {
        // ======== رسايل الجروب أوتوماتيك ========
        @JavascriptInterface
        public String waAutoGetQueue() { return WaListener.takeQueue(MainActivity.this); }

        @JavascriptInterface
        public void waAutoSetConfig(final boolean enabled, final String group) {
            getSharedPreferences(WaListener.PREFS, MODE_PRIVATE).edit()
                    .putBoolean("enabled", enabled).putString("group", group == null ? "" : group.trim()).apply();
        }

        @JavascriptInterface
        public String waAutoStatus() {
            try {
                SharedPreferences p = getSharedPreferences(WaListener.PREFS, MODE_PRIVATE);
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                JSONObject o = new JSONObject();
                o.put("listener", listenerEnabled());
                o.put("connected", WaListener.connected);
                o.put("any", p.getLong("any", 0));
                o.put("sdk", android.os.Build.VERSION.SDK_INT);
                o.put("battery", pm != null && pm.isIgnoringBatteryOptimizations(getPackageName()));
                o.put("last", p.getLong("last", 0));
                o.put("groups", new JSONArray(p.getString("groups", "[]")));
                return o.toString();
            } catch (Exception e) { return "{}"; }
        }

        // ======== الفويس ========
        @JavascriptInterface
        public String voiceStatus() { return VoiceBox.status(MainActivity.this); }

        @JavascriptInterface
        public void voiceDownload() { VoiceBox.download(MainActivity.this); }

        @JavascriptInterface
        public void voiceSetAuto(final boolean on) { VoiceBox.prefs(MainActivity.this).edit().putBoolean("auto", on).apply(); }

        @JavascriptInterface
        public String voiceList() { return VoiceBox.list(MainActivity.this); }

        @JavascriptInterface
        public void voiceRead(final String uri) { VoiceBox.read(MainActivity.this, uri); }

        @JavascriptInterface
        public void voicePlay(final String uri) { runOnUiThread(() -> VoiceBox.play(MainActivity.this, uri)); }

        @JavascriptInterface
        public void voicePickFolder() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, VoiceBox.startFolder(MainActivity.this));
                try { startActivityForResult(i, PICK_VOICE_FOLDER); }
                catch (Exception e) { Toast.makeText(MainActivity.this, "الموبايل ده مش بيدعم اختيار الفولدر", Toast.LENGTH_LONG).show(); }
            });
        }

        @JavascriptInterface
        public void waAutoRebind() { WaListener.rebind(MainActivity.this); }

        // أندرويد 13 وأحدث بيقفل «الوصول للإشعارات» للبرامج اللي من بره المتجر لحد ما يتسمح بيها من هنا
        @JavascriptInterface
        public void openAppInfo() {
            runOnUiThread(() -> {
                try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { Toast.makeText(MainActivity.this, "افتح الإعدادات ← التطبيقات ← الورشة", Toast.LENGTH_LONG).show(); }
            });
        }

        @JavascriptInterface
        public void openNotificationAccess() {
            runOnUiThread(() -> {
                try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
                catch (Exception e) { Toast.makeText(MainActivity.this, "افتح الإعدادات ← الإشعارات ← الوصول للإشعارات", Toast.LENGTH_LONG).show(); }
            });
        }

        @JavascriptInterface
        public void openBatterySettings() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void driveConnect() {
            withDrive(true, "error", token -> {
                String mail = email(token);
                driveEvent("{\"type\":\"connected\",\"email\":" + JSONObject.quote(mail) + "}");
            });
        }

        @JavascriptInterface
        public void driveBackup(final String json, final String name, final boolean interactive) {
            withDrive(interactive, "backup", token -> {
                try {
                    uploadBackup(token, json, name);
                    driveEvent("{\"type\":\"backup\",\"ok\":true,\"interactive\":" + interactive + "}");
                } catch (UnknownHostException e) {
                    driveEvent("{\"type\":\"backup\",\"ok\":false,\"error\":\"no_network\",\"interactive\":" + interactive + "}");
                } catch (Exception e) {
                    driveEvent("{\"type\":\"backup\",\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + ",\"interactive\":" + interactive + "}");
                }
            });
        }

        @JavascriptInterface
        public void driveList(final boolean interactive) {
            withDrive(interactive, "list", token -> {
                try {
                    JSONArray files = listBackups(token, folderId(token));
                    driveEvent("{\"type\":\"list\",\"ok\":true,\"files\":" + files + "}");
                } catch (Exception e) {
                    driveEvent("{\"type\":\"list\",\"ok\":false,\"error\":" + JSONObject.quote(e instanceof UnknownHostException ? "no_network" : String.valueOf(e.getMessage())) + "}");
                }
            });
        }

        @JavascriptInterface
        public void driveDownload(final String id) {
            withDrive(true, "download", token -> {
                try {
                    String content = http("GET", "https://www.googleapis.com/drive/v3/files/" + q(id) + "?alt=media", token, null, null);
                    driveEvent("{\"type\":\"download\",\"ok\":true,\"content\":" + JSONObject.quote(content) + "}");
                } catch (Exception e) {
                    driveEvent("{\"type\":\"download\",\"ok\":false,\"error\":" + JSONObject.quote(e instanceof UnknownHostException ? "no_network" : String.valueOf(e.getMessage())) + "}");
                }
            });
        }

        @JavascriptInterface
        public void driveSignOut() { driveToken = null; }

        @JavascriptInterface
        public String getContacts() {
            if (!hasContactsPermission()) return "[]";
            JSONArray arr = new JSONArray();
            try (Cursor c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
                while (c != null && c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("name", c.getString(0));
                    o.put("phone", c.getString(1));
                    arr.put(o);
                }
            } catch (Exception e) { }
            return arr.toString();
        }

        @JavascriptInterface
        public void requestContactsPermission() {
            runOnUiThread(() -> {
                if (!hasContactsPermission()) requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, PERM_CONTACTS);
            });
        }

        @JavascriptInterface
        public void pickContact(final String target) {
            runOnUiThread(() -> {
                contactTarget = target == null ? "" : target;
                try {
                    Intent i = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
                    startActivityForResult(i, PICK_CONTACT);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "مش لاقي جهات الاتصال", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public String getClipboard() {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence t = clip.getItemAt(0).coerceToText(MainActivity.this);
                    return t == null ? "" : t.toString();
                }
            } catch (Exception e) { }
            return "";
        }

        @JavascriptInterface
        public void shareFile(final String b64, final String name, final String mime, final String text) {
            runOnUiThread(() -> {
                try {
                    File dir = new File(getCacheDir(), "shared");
                    dir.mkdirs();
                    File f = new File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
                    FileOutputStream out = new FileOutputStream(f);
                    out.write(Base64.decode(b64, Base64.DEFAULT));
                    out.close();
                    Uri uri = FileProvider.getUriForFile(MainActivity.this, "com.mostafa.warsha.files", f);
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
                    i.putExtra(Intent.EXTRA_STREAM, uri);
                    if (text != null && !text.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, text);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "إرسال النسخة"));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "حصلت مشكلة في إرسال الملف", Toast.LENGTH_LONG).show();
                }
            });
        }

        @JavascriptInterface
        public void shareText(final String text) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, "إرسال"));
            });
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            runOnUiThread(() -> openExternal(Uri.parse(url)));
        }

        @JavascriptInterface
        public void print(final String title) {
            runOnUiThread(() -> {
                PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
                String t = (title == null || title.isEmpty()) ? "تقرير الورشة" : title;
                pm.print(t, web.createPrintDocumentAdapter(t),
                        new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
            });
        }
    }
}
