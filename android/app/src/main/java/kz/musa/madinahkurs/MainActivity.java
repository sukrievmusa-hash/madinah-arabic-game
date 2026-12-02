package kz.musa.madinahkurs;

import android.Manifest;
import android.app.Activity;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.RecognizerIntent;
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
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/**
 * Приложение «Мединский курс»: показывает игру с сайта.
 * Игра обновляется сама (берётся с сайта), без интернета работает из сохранённого (service worker).
 *
 * Безопасность: никаких опасных разрешений (нет записи звука, нет установки приложений) —
 * голос распознаёт окно Google, обновление скачивается через браузер. Мост AndroidApp
 * отвечает только своей странице игры, все вызовы WebView — из главного потока.
 */
public class MainActivity extends Activity {
    static final String HOST = "sukrievmusa-hash.github.io";
    static final String PATH = "/madinah-arabic-game/";
    static final String START = "https://" + HOST + PATH + "madinah_arabic_game.html";
    static final int PICK_FILE = 7;
    static final int REQ_SPEECH = 8;
    static final int REQ_NOTIF = 9;
    static final int MAX_SAVE = 5 * 1024 * 1024; // файл прогресса не больше 5 МБ

    WebView web;
    FrameLayout root;
    View fullView;
    WebChromeClient.CustomViewCallback fullCb;
    ValueCallback<Uri[]> fileCb;
    volatile boolean ownPage; // true, только когда открыта наша страница игры

    static boolean isOurs(Uri u) {
        return u != null && "https".equals(u.getScheme()) && HOST.equals(u.getHost())
                && u.getPath() != null && u.getPath().startsWith(PATH);
    }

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
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(true);
        s.setUserAgentString(s.getUserAgentString() + " MedinskiyKursApp/1");
        web.setBackgroundColor(Color.parseColor("#F4F0E6"));
        web.addJavascriptInterface(new Bridge(), "AndroidApp");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (isOurs(u)) return false;
                if (req.isForMainFrame()) openOutside(u); // чужие ссылки — во внешнем браузере
                return true;
            }

            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                ownPage = isOurs(Uri.parse(url));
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

    /** Выполнить JS в странице — всегда из главного потока. */
    void evalJs(String code) {
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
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
        String sc = u.getScheme();
        if (!"https".equals(sc) && !"http".equals(sc) && !"tel".equals(sc) && !"mailto".equals(sc)) return; // никаких intent:// и прочих схем
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "Нет приложения, чтобы открыть ссылку", Toast.LENGTH_SHORT).show(); }
    }

    // ---------- голос: окно распознавания Google, приложению не нужен доступ к микрофону ----------
    void nsr(String type, String json) { evalJs("window.__nsr&&window.__nsr('" + type + "'," + json + ")"); }

    void startListen(String lang) {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите слово по-арабски");
        try {
            startActivityForResult(i, REQ_SPEECH);
            nsr("ready", "null");
        } catch (ActivityNotFoundException e) {
            nsr("error", "\"language-not-supported\"");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK_FILE && fileCb != null) {
            Uri[] r = (res == RESULT_OK && data != null && data.getData() != null) ? new Uri[]{data.getData()} : null;
            fileCb.onReceiveValue(r);
            fileCb = null;
            return;
        }
        if (req == REQ_SPEECH) {
            ArrayList<String> r = (res == RESULT_OK && data != null) ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
            if (r != null && !r.isEmpty()) nsr("result", new JSONArray(r).toString());
            else nsr("error", "\"no-speech\"");
            return;
        }
        super.onActivityResult(req, res, data);
    }

    // ---------- обновления: проверка + уведомление; скачивание — через браузер ----------
    void setupUpdates() {
        try { // фоновая проверка раз в 12 часов (работает и при закрытом приложении)
            JobScheduler js = (JobScheduler) getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null && js.getPendingJob(1) == null)
                js.schedule(new JobInfo.Builder(1, new ComponentName(this, UpdateJob.class))
                        .setPeriodic(12L * 60 * 60 * 1000).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build());
        } catch (Exception ignored) { }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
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

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override
    protected void onPause() { super.onPause(); web.onPause(); }

    @Override
    protected void onResume() { super.onResume(); web.onResume(); }

    @Override
    protected void onDestroy() {
        if (web != null) { web.removeJavascriptInterface("AndroidApp"); web.destroy(); web = null; }
        super.onDestroy();
    }

    /** Мост для игры. Каждый метод работает, только если открыта наша страница. */
    class Bridge {
        @JavascriptInterface
        public boolean isApp() { return true; }

        @JavascriptInterface
        public int versionCode() { return Upd.code(MainActivity.this); }

        @JavascriptInterface
        public boolean hasSpeech() {
            return ownPage && !getPackageManager().queryIntentActivities(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0).isEmpty();
        }

        @JavascriptInterface
        public void listen(String lang) {
            if (!ownPage || lang == null || !lang.matches("[a-zA-Z-]{2,10}")) return;
            runOnUiThread(() -> startListen(lang));
        }

        @JavascriptInterface
        public void stopListen() { }

        @JavascriptInterface
        public void cancelListen() { }

        /** Спросить сайт о новой версии; ответ придёт в игру через window.__updInfo. */
        @JavascriptInterface
        public void checkUpdate() {
            if (!ownPage) return;
            new Thread(() -> {
                JSONObject j = Upd.fetch();
                if (j != null && j.optInt("versionCode") > Upd.code(MainActivity.this) && isOurs(Uri.parse(j.optString("url"))))
                    evalJs("window.__updInfo&&__updInfo(" + j.toString() + ")");
            }).start();
        }

        /** Открыть загрузку новой версии в браузере — установку подтверждает сам человек. */
        @JavascriptInterface
        public void installUpdate(String url) {
            if (!ownPage || url == null || !isOurs(Uri.parse(url)) || !url.endsWith(".apk")) return;
            runOnUiThread(() -> openOutside(Uri.parse(url)));
            evalJs("window.__updState&&__updState('browser')");
        }

        @JavascriptInterface
        public void retry() { runOnUiThread(() -> web.loadUrl(START)); }

        /** Сохранить файл прогресса в «Загрузки». Возвращает true, если получилось. */
        @JavascriptInterface
        public boolean saveFile(String name, String text) {
            if (!ownPage || name == null || text == null || text.length() > MAX_SAVE) return false;
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            if (!safe.endsWith(".json")) safe += ".json";
            final String fn = safe;
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fn);
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (u == null) return false;
                    try (OutputStream os = getContentResolver().openOutputStream(u)) { if (os == null) return false; os.write(data); }
                } else {
                    File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) return false;
                    try (FileOutputStream os = new FileOutputStream(new File(dir, fn))) { os.write(data); }
                }
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Сохранено в «Загрузки»: " + fn, Toast.LENGTH_LONG).show());
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
