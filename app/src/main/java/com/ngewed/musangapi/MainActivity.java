package com.ngewed.musangapi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Client/manager MusangAPI (GemuseAPI).
 *
 * Aplikasi ini BUKAN server: dia hanya membuka UI chat server MusangAPI
 * lewat WebView. Server jalan terpisah — di Termux HP ini atau di VPS —
 * dan akun-akun muse.ai diatur di server (lewat `gemuse login`),
 * bukan di aplikasi ini.
 *
 * - Alamat server default: 127.0.0.1:18610 (bisa diubah user, tersimpan).
 * - Status server dicek lewat GET /healthz di thread latar; tidak pernah
 *   memblokir UI. Kalau server mati, WebView tetap menampilkan halaman
 *   error-nya sendiri dan pill status menunjukkan "Server mati".
 * - Tidak ada kredensial, password, atau key di mana pun di aplikasi ini.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "musangapi";
    private static final String KEY_SERVER = "server_address";
    private static final String DEFAULT_SERVER = "127.0.0.1:18610";
    private static final String KEY_STATE = "webview_state";
    private static final long HEALTH_CHECK_INTERVAL_MS = 30_000L;
    private static final int HEALTH_TIMEOUT_MS = 3_000;

    private WebView webView;
    private TextView statusText;
    private ProgressBar progressBar;
    private SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable healthCheckTask = new Runnable() {
        @Override
        public void run() {
            checkHealth();
            mainHandler.postDelayed(this, HEALTH_CHECK_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        statusText = findViewById(R.id.status_text);
        progressBar = findViewById(R.id.webview_progress);

        Button serverButton = findViewById(R.id.btn_server);
        serverButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showServerDialog();
            }
        });
        Button reloadButton = findViewById(R.id.btn_reload);
        reloadButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadChat();
                checkHealth();
            }
        });

        webView = findViewById(R.id.webview);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setSupportZoom(true);
        webView.getSettings().setBuiltInZoomControls(true);
        webView.getSettings().setDisplayZoomControls(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String host = request.getUrl().getHost();
                String serverHost = getServerHost();
                if (host == null || host.equals(serverHost)) return false;
                // Link keluar dari server dibuka di browser luar.
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(request.getUrl().toString())));
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request.isForMainFrame()) {
                    Toast.makeText(MainActivity.this,
                            "Server tidak bisa dijangkau — cek alamat server "
                                    + "atau nyalakan server di Termux (gemuse start).",
                            Toast.LENGTH_LONG).show();
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress == 100 ? View.GONE : View.VISIBLE);
            }
        });

        boolean restored = false;
        if (savedInstanceState != null) {
            Bundle state = savedInstanceState.getBundle(KEY_STATE);
            if (state != null) {
                webView.restoreState(state);
                restored = true;
            }
        }
        if (!restored) {
            loadChat();
        }
        setStatusChecking();
        checkHealth();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        mainHandler.post(healthCheckTask);
    }

    @Override
    protected void onPause() {
        super.onPause();
        mainHandler.removeCallbacks(healthCheckTask);
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            Bundle state = new Bundle();
            webView.saveState(state);
            outState.putBundle(KEY_STATE, state);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(healthCheckTask);
        if (webView != null) {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) parent.removeView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /** Alamat server mentah dari pengaturan, mis. "127.0.0.1:18610". */
    private String getServerAddress() {
        String saved = prefs.getString(KEY_SERVER, DEFAULT_SERVER);
        return normalizeAddress(saved == null || saved.trim().isEmpty()
                ? DEFAULT_SERVER : saved);
    }

    /** Host saja (tanpa port), untuk membandingkan host navigasi WebView. */
    private String getServerHost() {
        String addr = getServerAddress();
        int colon = addr.indexOf(':');
        return colon >= 0 ? addr.substring(0, colon) : addr;
    }

    /** Buang skema http(s)://, slash akhir, dan suffix /chat kalau ikut ketik. */
    static String normalizeAddress(String raw) {
        String s = raw.trim();
        if (s.startsWith("http://")) s = s.substring(7);
        if (s.startsWith("https://")) s = s.substring(8);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.endsWith("/chat")) s = s.substring(0, s.length() - 5);
        return s;
    }

    private String chatUrl() {
        return "http://" + getServerAddress() + "/chat";
    }

    private String healthUrl() {
        return "http://" + getServerAddress() + "/healthz";
    }

    private void loadChat() {
        if (webView != null) webView.loadUrl(chatUrl());
    }

    private void setStatusChecking() {
        statusText.setText("\u25CF Memeriksa\u2026");
        statusText.setTextColor(0xFFB0BEC5);
    }

    private void setStatus(final boolean up) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (up) {
                    statusText.setText("\u25CF Server jalan");
                    statusText.setTextColor(0xFF66BB6A);
                } else {
                    statusText.setText("\u25CF Server mati");
                    statusText.setTextColor(0xFFEF5350);
                }
            }
        });
    }

    /** GET /healthz di thread latar; hasil hanya mengubah pill status. */
    private void checkHealth() {
        final String url = healthUrl();
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean up = false;
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(HEALTH_TIMEOUT_MS);
                    conn.setReadTimeout(HEALTH_TIMEOUT_MS);
                    conn.setRequestMethod("GET");
                    up = conn.getResponseCode() == 200;
                } catch (IOException ignored) {
                    up = false;
                } finally {
                    if (conn != null) conn.disconnect();
                }
                setStatus(up);
            }
        }).start();
    }

    /** Dialog edit alamat server; disimpan ke SharedPreferences. */
    private void showServerDialog() {
        final EditText input = new EditText(this);
        input.setText(getServerAddress());
        input.setHint("127.0.0.1:18610");
        input.setSingleLine(true);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);
        input.setTextColor(0xFFFFFFFF);
        input.setHintTextColor(0xFFB0BEC5);

        new AlertDialog.Builder(this)
                .setTitle("Alamat server")
                .setMessage("Server MusangAPI (Termux di HP ini atau VPS). "
                        + "Contoh: 127.0.0.1:18610 atau 192.168.1.5:18610")
                .setView(input)
                .setPositiveButton("Simpan", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String addr = normalizeAddress(input.getText().toString());
                        if (addr.isEmpty()) addr = DEFAULT_SERVER;
                        prefs.edit().putString(KEY_SERVER, addr).apply();
                        Toast.makeText(MainActivity.this,
                                "Alamat server: " + addr, Toast.LENGTH_SHORT).show();
                        setStatusChecking();
                        loadChat();
                        checkHealth();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }
}
