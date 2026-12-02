package kz.musa.madinahkurs;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.provider.Settings;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * Приложение «Мединский курс»: показывает игру с сайта.
 * Игра обновляется сама (берётся с сайта), без интернета работает из сохранённого (service worker).
 */
public class MainActivity extends Activity {
    static final String HOST = "sukrievmusa-hash.github.io";
    static final String PATH = "/madinah-arabic-game/";
    static final String START = "https://" + HOST + PATH + "madinah_arabic_game.html";
    static final int PICK_FILE = 7;
    static final int REQ_MIC = 8;
    static final int REQ_NOTIF = 9;
    static final String ACT_INSTALL = "kz.musa.madinahkurs.INSTALL_DONE";

    WebView web;
    FrameLayout root;
    View fullView;
    WebChromeClient.CustomViewCallback fullCb;
    ValueCallback<Uri[]> fileCb;
    SpeechRecognizer sr;      // встроенное распознавание речи Android (в WebView своего нет)
    String pendingLang;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#F4F0E6"));
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100); // размер текста задаётся в настройках игры
        s.setAllowFileAccess(false);
        s.setUserAgentString(s.getUserAgentString() + " MedinskiyKursApp/1");
        web.setBackgroundColor(Color.parseColor("#F4F0E6"));
        web.addJavascriptInterface(new Bridge(), "AndroidApp");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("https".equals(u.getScheme()) && HOST.equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith(PATH)) return false;
                openOutside(u);
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) v.loadUrl("file:///android_asset/offline.html");
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) { // полноэкранное видео
                if (fullView != null) { cb.onCustomViewHidden(); return; }
                fullView = view; fullCb = cb;
                root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            }

            @Override
            public void onHideCustomView() { hideFull(); }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) { // восстановление прогресса из файла
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(Intent.createChooser(i, "Файл прогресса"), PICK_FILE); }
                catch (ActivityNotFoundException e) { fileCb = null; return false; }
                return true;
            }
        });

        setupUpdates();
        if (saved != null) web.restoreState(saved);
        else web.loadUrl(START);
    }

    void hideFull() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        web.setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (fullCb != null) fullCb.onCustomViewHidden();
        fullCb = null;
    }

    void openOutside(Uri u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "Нет приложения, чтобы открыть ссылку", Toast.LENGTH_SHORT).show(); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK_FILE && fileCb != null) {
            Uri[] r = (res == RESULT_OK && data != null && data.getData() != null) ? new Uri[]{data.getData()} : null;
            fileCb.onReceiveValue(r);
            fileCb = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    public void onBackPressed() {
        if (fullView != null) { hideFull(); return; }
        // кнопка «назад»: игра сама решает — закрыть окно, выйти из занятия или (на главной) закрыть приложение
        web.evaluateJavascript("(function(){try{return window.__appBack?!!window.__appBack():false}catch(e){return false}})()", v -> {
            if (!"true".equals(v)) {
                if (web.getUrl() != null && web.getUrl().startsWith("file:")) { web.loadUrl(START); return; }
                finish();
            }
        });
    }


    // ---------- голосовой ввод: игре в WebView нужен свой «слух», его даёт Android ----------
    void js(String type, String json) {
        web.evaluateJavascript("window.__nsr&&window.__nsr('" + type + "'," + json + ")", null);
    }

    void startListen(String lang) {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingLang = lang;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC); // окно «Разрешить» — один раз
            return;
        }
        killSr();
        sr = SpeechRecognizer.createSpeechRecognizer(this);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle b) { js("ready", "null"); }
            public void onBeginningOfSpeech() { js("speech", "null"); }
            public void onRmsChanged(float v) { }
            public void onBufferReceived(byte[] b) { }
            public void onEndOfSpeech() { js("speechend", "null"); }
            public void onPartialResults(Bundle b) { }
            public void onEvent(int t, Bundle b) { }
            public void onError(int e) { js("error", JSONObject.quote(errName(e))); }
            public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                js("result", new JSONArray(r == null ? new ArrayList<String>() : r).toString());
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        sr.startListening(i);
    }

    static String errName(int e) {
        switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH: return "nomatch";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "no-speech";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER: return "network";
            case SpeechRecognizer.ERROR_AUDIO: return "audio-capture";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "not-allowed";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "audio-capture";
            case 12: case 13: return "language-not-supported"; // ERROR_LANGUAGE_NOT_SUPPORTED / UNAVAILABLE (API 31)
            default: return "error-" + e;
        }
    }

    void killSr() {
        if (sr != null) { try { sr.cancel(); sr.destroy(); } catch (Exception ignored) { } sr = null; }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_MIC) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && pendingLang != null) startListen(pendingLang);
            else js("error", "\"not-allowed\"");
            pendingLang = null;
            return;
        }
        super.onRequestPermissionsResult(req, perms, res);
    }

    @Override
    protected void onDestroy() { killSr(); super.onDestroy(); }


    // ---------- обновления приложения ----------
    void evalJs(String code) { web.evaluateJavascript(code, null); }

    void setupUpdates() {
        try { // фоновая проверка раз в 12 часов (работает и при закрытом приложении)
            JobScheduler js = (JobScheduler) getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null && js.getPendingJob(1) == null)
                js.schedule(new JobInfo.Builder(1, new ComponentName(this, UpdateJob.class))
                        .setPeriodic(12L * 60 * 60 * 1000).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build());
        } catch (Exception ignored) { }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF); // разрешить уведомления
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
                if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (ask != null) { ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(ask); evalJs("window.__updState&&__updState('install')"); }
                } else if (st != PackageInstaller.STATUS_SUCCESS) {
                    evalJs("window.__updState&&__updState('fail')");
                }
            }
        };
        IntentFilter f = new IntentFilter(ACT_INSTALL);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(r, f);
    }

    /** Скачать APK с сайта игры и установить (Android спросит подтверждение). */
    void downloadAndInstall(String url) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))));
                evalJs("window.__updState&&__updState('perm')");
                return;
            }
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            long total = c.getContentLength();
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            int id = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (InputStream in = c.getInputStream(); OutputStream out = s.openWrite("update", 0, total > 0 ? total : -1)) {
                    byte[] buf = new byte[32768];
                    long got = 0;
                    int n, last = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        got += n;
                        int pct = total > 0 ? (int) (got * 100 / total) : 0;
                        if (pct != last) { last = pct; evalJs("window.__updState&&__updState('progress'," + pct + ")"); }
                    }
                    s.fsync(out);
                }
                Intent done = new Intent(ACT_INSTALL).setPackage(getPackageName());
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                s.commit(PendingIntent.getBroadcast(this, id, done, fl).getIntentSender());
            }
        } catch (Exception e) {
            evalJs("window.__updState&&__updState('fail')");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override
    protected void onPause() { super.onPause(); web.onPause(); killSr(); }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); }

    class Bridge {
        @JavascriptInterface
        public boolean isApp() { return true; }

        @JavascriptInterface
        public int versionCode() { return Upd.code(MainActivity.this); }

        /** Спросить сайт о новой версии; ответ придёт в игру через window.__updInfo. */
        @JavascriptInterface
        public void checkUpdate() {
            new Thread(() -> {
                JSONObject j = Upd.fetch();
                if (j != null && j.optInt("versionCode") > Upd.code(MainActivity.this))
                    evalJs("window.__updInfo&&__updInfo(" + j.toString() + ")");
            }).start();
        }

        @JavascriptInterface
        public void installUpdate(String url) {
            if (url == null || !url.startsWith("https://" + HOST + PATH)) return; // только наш сайт
            new Thread(() -> downloadAndInstall(url)).start();
        }

        @JavascriptInterface
        public boolean hasSpeech() { return SpeechRecognizer.isRecognitionAvailable(MainActivity.this); }

        @JavascriptInterface
        public void listen(String lang) { runOnUiThread(() -> startListen(lang)); }

        @JavascriptInterface
        public void stopListen() { runOnUiThread(() -> { if (sr != null) sr.stopListening(); }); }

        @JavascriptInterface
        public void cancelListen() { runOnUiThread(() -> killSr()); }

        @JavascriptInterface
        public void retry() { runOnUiThread(() -> web.loadUrl(START)); }

        /** Сохранить файл прогресса в «Загрузки». Возвращает true, если получилось. */
        @JavascriptInterface
        public boolean saveFile(String name, String text) {
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (u == null) return false;
                    try (OutputStream os = getContentResolver().openOutputStream(u)) { if (os == null) return false; os.write(data); }
                } else {
                    File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) return false;
                    try (FileOutputStream os = new FileOutputStream(new File(dir, safe))) { os.write(data); }
                }
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Сохранено в «Загрузки»: " + safe, Toast.LENGTH_LONG).show());
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
