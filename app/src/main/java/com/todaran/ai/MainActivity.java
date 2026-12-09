package com.todaran.ai;

import android.app.Activity;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.nio.charset.Charset;
import java.util.Locale;

public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {
    private static final String APP_URL = "https://todaran-ai.onrender.com";
    private WebView webView;
    private NfcAdapter nfcAdapter;
    private boolean scanRequested = false;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        nfcAdapter = NfcAdapter.getDefaultAdapter(this);
        webView = new WebView(this);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setMediaPlaybackRequiresUserGesture(false);
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient());
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        setContentView(webView);
        if (state == null) webView.loadUrl(APP_URL);
        else webView.restoreState(state);
    }

    private void beginNfcScan() {
        if (nfcAdapter == null) {
            Toast.makeText(this, "این گوشی NFC ندارد.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!nfcAdapter.isEnabled()) {
            Toast.makeText(this, "ابتدا NFC گوشی را از تنظیمات روشن کن.", Toast.LENGTH_LONG).show();
            return;
        }
        scanRequested = true;
        enableNfcReader();
        Toast.makeText(this, "گوشی را به تگ NFC نزدیک کن.", Toast.LENGTH_LONG).show();
    }

    private void enableNfcReader() {
        if (nfcAdapter != null && nfcAdapter.isEnabled() && scanRequested) {
            nfcAdapter.enableReaderMode(this, this,
                NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B |
                NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V,
                null);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        enableNfcReader();
    }

    @Override protected void onPause() {
        super.onPause();
        if (nfcAdapter != null) nfcAdapter.disableReaderMode(this);
    }

    @Override public void onTagDiscovered(Tag tag) {
        String result = readTag(tag);
        scanRequested = false;
        runOnUiThread(() -> {
            Toast.makeText(this, "تگ NFC خوانده شد.", Toast.LENGTH_SHORT).show();
            String safe = result.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "\\n").replace("\r", "");
            if (webView != null) webView.evaluateJavascript(
                "if(window.onNfcTag){window.onNfcTag('" + safe + "')}", null);
        });
    }

    private String readTag(Tag tag) {
        StringBuilder out = new StringBuilder();
        byte[] id = tag.getId();
        out.append("شناسه تگ: ");
        for (byte b : id) out.append(String.format(Locale.US, "%02X", b));
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) {
            out.append("\\nاین تگ NDEF نیست؛ فقط شناسه قابل خواندن بود.");
            return out.toString();
        }
        try {
            ndef.connect();
            NdefMessage message = ndef.getNdefMessage();
            if (message != null) {
                for (NdefRecord record : message.getRecords()) {
                    if (record.getTnf() == NdefRecord.TNF_WELL_KNOWN &&
                        java.util.Arrays.equals(record.getType(), NdefRecord.RTD_TEXT)) {
                        byte[] payload = record.getPayload();
                        int languageLength = payload[0] & 0x3F;
                        String text = new String(payload, 1 + languageLength,
                            payload.length - 1 - languageLength, Charset.forName("UTF-8"));
                        out.append("\\nمتن: ").append(text);
                    } else if (record.getTnf() == NdefRecord.TNF_WELL_KNOWN &&
                        java.util.Arrays.equals(record.getType(), NdefRecord.RTD_URI)) {
                        byte[] payload = record.getPayload();
                        String uri = new String(payload, 1, payload.length - 1, Charset.forName("UTF-8"));
                        out.append("\\nنشانی: ").append(uri);
                    }
                }
            }
        } catch (Exception e) {
            out.append("\\nخواندن محتوای تگ ممکن نشد.");
        } finally {
            try { ndef.close(); } catch (Exception ignored) {}
        }
        return out.toString();
    }

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        if (webView != null) webView.saveState(outState);
        super.onSaveInstanceState(outState);
    }

    private class AndroidBridge {
        @JavascriptInterface public void startNfcScan() {
            runOnUiThread(() -> beginNfcScan());
        }
    }
}