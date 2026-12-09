package com.todaran.ai;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {
    private static final String APP_URL = "https://todaran-ai.onrender.com";
    private static final int DEVICE_PERMISSION_REQUEST = 4102;
    private WebView webView;
    private NfcAdapter nfcAdapter;
    private boolean scanRequested = false;
    private boolean permissionPromptStarted = false;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        nfcAdapter = NfcAdapter.getDefaultAdapter(this);
        webView = new WebView(this);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setMediaPlaybackRequiresUserGesture(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (!permissionPromptStarted) {
                    permissionPromptStarted = true;
                    requestNearbyDevicePermissions();
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        setContentView(webView);
        if (state == null) webView.loadUrl(APP_URL); else webView.restoreState(state);
    }

    private void requestNearbyDevicePermissions() {
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED)
                needed.add(Manifest.permission.NEARBY_WIFI_DEVICES);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);

        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), DEVICE_PERMISSION_REQUEST);
        } else {
            Toast.makeText(this, "مجوزهای دستگاه‌های نزدیک قبلاً فعال هستند.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == DEVICE_PERMISSION_REQUEST) {
            boolean allGranted = true;
            for (int result : grantResults) if (result != PackageManager.PERMISSION_GRANTED) allGranted = false;
            Toast.makeText(this,
                allGranted ? "مجوزهای درخواستی فعال شدند." : "بعضی مجوزها رد شدند؛ از تنظیمات برنامه می‌توانی فعالشان کنی.",
                Toast.LENGTH_LONG).show();
        }
    }

    private void beginNfcScan() {
        if (nfcAdapter == null) { Toast.makeText(this, "این گوشی NFC ندارد.", Toast.LENGTH_LONG).show(); return; }
        if (!nfcAdapter.isEnabled()) { Toast.makeText(this, "ابتدا NFC گوشی را روشن کن.", Toast.LENGTH_LONG).show(); return; }
        scanRequested = true; enableNfcReader();
        Toast.makeText(this, "گوشی را به تگ NFC نزدیک کن.", Toast.LENGTH_LONG).show();
    }
    private void enableNfcReader() {
        if (nfcAdapter != null && nfcAdapter.isEnabled() && scanRequested)
            nfcAdapter.enableReaderMode(this, this, NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B | NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V, null);
    }
    @Override protected void onResume() { super.onResume(); enableNfcReader(); }
    @Override protected void onPause() { super.onPause(); if (nfcAdapter != null) nfcAdapter.disableReaderMode(this); }

    @Override public void onTagDiscovered(Tag tag) {
        String result = readTag(tag); scanRequested = false;
        runOnUiThread(() -> {
            Toast.makeText(this, "تگ NFC خوانده شد.", Toast.LENGTH_SHORT).show();
            String safe = result.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "");
            if (webView != null) webView.evaluateJavascript("if(window.onNfcTag){window.onNfcTag('" + safe + "')}", null);
        });
    }
    private String readTag(Tag tag) {
        StringBuilder out = new StringBuilder("شناسه تگ: ");
        for (byte b : tag.getId()) out.append(String.format(Locale.US, "%02X", b));
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) return out.append("\\nاین تگ NDEF نیست؛ فقط شناسه قابل خواندن بود.").toString();
        try {
            ndef.connect(); NdefMessage message = ndef.getNdefMessage();
            if (message != null) for (NdefRecord record : message.getRecords()) {
                if (record.getTnf() == NdefRecord.TNF_WELL_KNOWN && java.util.Arrays.equals(record.getType(), NdefRecord.RTD_TEXT)) {
                    byte[] p = record.getPayload(); int lang = p[0] & 0x3F;
                    out.append("\\nمتن: ").append(new String(p, 1 + lang, p.length - 1 - lang, Charset.forName("UTF-8")));
                } else if (record.getTnf() == NdefRecord.TNF_WELL_KNOWN && java.util.Arrays.equals(record.getType(), NdefRecord.RTD_URI)) {
                    byte[] p = record.getPayload(); if (p.length > 1) out.append("\\nنشانی: ").append(new String(p, 1, p.length - 1, Charset.forName("UTF-8")));
                }
            }
        } catch (Exception e) { out.append("\\nخواندن محتوای تگ ممکن نشد."); }
        finally { try { ndef.close(); } catch (Exception ignored) {} }
        return out.toString();
    }

    @Override public void onBackPressed() { if (webView != null && webView.canGoBack()) webView.goBack(); else super.onBackPressed(); }
    @Override protected void onSaveInstanceState(Bundle outState) { if (webView != null) webView.saveState(outState); super.onSaveInstanceState(outState); }

    private class AndroidBridge {
        @JavascriptInterface public void startNfcScan() { runOnUiThread(() -> beginNfcScan()); }
        @JavascriptInterface public void requestDevicePermissions() { runOnUiThread(() -> requestNearbyDevicePermissions()); }
    }
}