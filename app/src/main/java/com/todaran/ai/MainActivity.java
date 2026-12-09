package com.todaran.ai;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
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
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.nio.charset.Charset;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {
    private static final String APP_URL = "https://todaran-ai.onrender.com";
    private static final int REQUEST_BT_CONNECT = 4102;
    private static final int REQUEST_BT_SCAN = 4103;
    private WebView webView;
    private NfcAdapter nfcAdapter;
    private boolean scanRequested = false;
    private String pendingBluetoothTarget = "";
    private final LinkedHashMap<String, BluetoothDevice> discoveredDevices = new LinkedHashMap<>();
    private boolean receiverRegistered = false;
    private final Handler btHandler = new Handler(Looper.getMainLooper());
    private final Runnable finishScan = () -> finishBluetoothScan();
    private final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device != null) { try { discoveredDevices.put(device.getAddress(), device); } catch (SecurityException ignored) {} }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) finishBluetoothScan();
        }
    };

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
        if (state == null) webView.loadUrl(APP_URL); else webView.restoreState(state);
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

    private void beginBluetoothScan(String target) {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) { tellPage("این گوشی بلوتوث ندارد."); return; }
        pendingBluetoothTarget = target == null ? "" : target.trim();
        try {
            if (!adapter.isEnabled()) { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); tellPage("بلوتوث خاموش بود؛ آن را روشن کن و دوباره فرمان بده."); return; }
            ArrayList<String> needed = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= 31) {
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_SCAN);
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT);
            } else if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
            if (!needed.isEmpty()) { requestPermissions(needed.toArray(new String[0]), REQUEST_BT_SCAN); return; }
            discoveredDevices.clear();
            IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
            filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(btReceiver, filter, Context.RECEIVER_NOT_EXPORTED); else registerReceiver(btReceiver, filter);
            receiverRegistered = true;
            adapter.cancelDiscovery();
            if (!adapter.startDiscovery()) { finishBluetoothScan(); tellPage("اسکن بلوتوث شروع نشد؛ بلوتوث و مجوزها را بررسی کن."); return; }
            tellPage("در حال جست‌وجوی دستگاه‌های بلوتوث اطراف…");
            btHandler.removeCallbacks(finishScan); btHandler.postDelayed(finishScan, 15000);
        } catch (SecurityException e) { tellPage("مجوز Nearby devices یا Bluetooth Scan داده نشد."); }
    }

    private void finishBluetoothScan() {
        btHandler.removeCallbacks(finishScan);
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        try { if (adapter != null && adapter.isDiscovering()) adapter.cancelDiscovery(); } catch (SecurityException ignored) {}
        if (receiverRegistered) { try { unregisterReceiver(btReceiver); } catch (Exception ignored) {} receiverRegistered = false; }
        showBluetoothResults();
    }

    private void showBluetoothResults() {
        ArrayList<BluetoothDevice> devices = new ArrayList<>(discoveredDevices.values());
        JSONArray actualResults = new JSONArray();
        ArrayList<String> labels = new ArrayList<>();
        int matched = -1;
        for (int i = 0; i < devices.size(); i++) {
            BluetoothDevice device = devices.get(i);
            String name = "نامشخص";
            String bond = "found";
            try {
                String actualName = device.getName();
                if (actualName != null && !actualName.trim().isEmpty()) name = actualName.trim();
                if (device.getBondState() == BluetoothDevice.BOND_BONDED) bond = "paired";
            } catch (SecurityException ignored) {}
            JSONObject item = new JSONObject();
            try {
                item.put("name", name);
                item.put("bondState", bond);
                item.put("connectionState", "unknown");
            } catch (Exception ignored) {}
            actualResults.put(item);
            labels.add(name + (bond.equals("paired") ? " • جفت‌شده" : " • فقط پیدا شده"));
            if (!pendingBluetoothTarget.isEmpty() && name.toLowerCase(Locale.ROOT).contains(pendingBluetoothTarget.toLowerCase(Locale.ROOT))) matched = i;
        }
        final int matchedIndex = matched;
        if (webView != null) {
            webView.evaluateJavascript("if(window.onBluetoothResults){window.onBluetoothResults(" + actualResults.toString() + ")}", null);
        }
        if (devices.isEmpty()) {
            tellPage("اسکن واقعی اندروید تمام شد؛ هیچ دستگاهی پیدا نشد. ممکن است دستگاه مقصد قابل کشف نباشد.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("دستگاه‌های واقعی پیدا‌شده توسط اندروید")
            .setItems(labels.toArray(new String[0]), (dialog, which) -> pairOrOpenDevice(devices.get(which)))
            .setNegativeButton("بستن", (dialog, which) -> tellPage("انتخاب دستگاه لغو شد."))
            .show();
        if (matchedIndex >= 0) tellPage("دستگاه موردنظر در اسکن واقعی پیدا شد: " + labels.get(matchedIndex) + "؛ برای جفت‌سازی آن را انتخاب کن.");
    }

    private void pairOrOpenDevice(BluetoothDevice device) {
        try {
            if (device.getBondState() == BluetoothDevice.BOND_BONDED) {
                tellPage("دستگاه از قبل جفت شده است؛ تنظیمات بلوتوث باز می‌شود تا اتصال/خروجی صدا را انتخاب کنی.");
            } else {
                boolean started = device.createBond();
                tellPage(started ? "درخواست جفت‌سازی ارسال شد؛ پنجره سیستم را تأیید کن. اتصال و پخش صدا به پشتیبانی دستگاه و انتخاب خروجی صدا بستگی دارد." : "شروع جفت‌سازی ممکن نشد؛ از تنظیمات بلوتوث گوشی اقدام کن.");
            }
            startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
        } catch (SecurityException e) { tellPage("مجوز Bluetooth Connect لازم است."); }
    }

    private void openBluetoothSettings(String target) {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) { tellPage("این گوشی بلوتوث ندارد."); return; }
        try {
            if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                pendingBluetoothTarget = target;
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_BT_CONNECT);
                return;
            }
            if (!adapter.isEnabled()) {
                startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                tellPage("بلوتوث خاموش بود؛ آن را روشن کن و دوباره فرمان اتصال را بگو.");
                return;
            }
            String matched = "";
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                String name = device.getName();
                if (name != null && !target.isEmpty() && name.toLowerCase(Locale.ROOT).contains(target.toLowerCase(Locale.ROOT))) { matched = name; break; }
            }
            startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
            if (!matched.isEmpty()) tellPage("دستگاه «" + matched + "» از قبل جفت شده است. صفحه بلوتوث باز شد؛ آن را انتخاب کن تا اتصال برقرار شود.");
            else tellPage("صفحه بلوتوث باز شد. دستگاه «" + target + "» را از فهرست انتخاب و در صورت درخواست، جفت‌سازی را تأیید کن.");
        } catch (SecurityException e) { tellPage("مجوز بلوتوث داده نشد؛ از تنظیمات برنامه مجوز Nearby devices را فعال کن."); }
    }
    private void tellPage(String message) {
        runOnUiThread(() -> {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            if (webView != null) {
                String safe = message.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ");
                webView.evaluateJavascript("if(window.onBluetoothStatus){window.onBluetoothStatus('" + safe + "')}", null);
            }
        });
    }
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_BT_SCAN) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) beginBluetoothScan(pendingBluetoothTarget);
            else tellPage("برای جست‌وجوی دستگاه‌ها، مجوز Nearby devices لازم است.");
        } else if (requestCode == REQUEST_BT_CONNECT) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) openBluetoothSettings(pendingBluetoothTarget);
            else tellPage("برای استفاده از بلوتوث، مجوز Nearby devices لازم است.");
        }
    }

    @Override public void onBackPressed() { if (webView != null && webView.canGoBack()) webView.goBack(); else super.onBackPressed(); }
    @Override protected void onSaveInstanceState(Bundle outState) { if (webView != null) webView.saveState(outState); super.onSaveInstanceState(outState); }

    private class AndroidBridge {
        @JavascriptInterface public void startNfcScan() { runOnUiThread(() -> beginNfcScan()); }
        @JavascriptInterface public void startBluetoothScan(String deviceName) {
            String target = deviceName == null ? "" : deviceName.trim();
            runOnUiThread(() -> beginBluetoothScan(target));
        }
        @JavascriptInterface public void connectBluetooth(String deviceName) {
            String target = deviceName == null ? "" : deviceName.trim();
            runOnUiThread(() -> openBluetoothSettings(target));
        }
    }
}