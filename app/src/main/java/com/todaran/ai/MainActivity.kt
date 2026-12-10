package com.todaran.ai
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

class MainActivity : Activity(), NfcAdapter.ReaderCallback {
    private lateinit var webView: WebView
    private val handler = Handler(Looper.getMainLooper())
    private var pendingAction: (() -> Unit)? = null
    private var nfcAdapter: NfcAdapter? = null
    private var nfcRequested = false
    private var bleCallback: ScanCallback? = null
    private var bleScanning = false
    private val bleResults = linkedMapOf<String, String>()
    private var wifiReceiverRegistered = false
    @Volatile private var launchableAppsCache: List<Pair<String, String>>? = null

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val updated = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
            if (updated) publishWifiResults() else showMessage("اندروید نتایج تازه‌ای برنگرداند؛ ممکن است اسکن محدود یا رد شده باشد.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.allowContentAccess = false
        webView.settings.allowFileAccessFromFileURLs = false
        webView.settings.allowUniversalAccessFromFileURLs = false
        webView.settings.javaScriptCanOpenWindowsAutomatically = false
        webView.settings.setSupportMultipleWindows(false)
        webView.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                handleNavigation(request?.url?.toString().orEmpty())
            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                handleNavigation(url.orEmpty())
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == "file:///android_asset/index.html") {
                    evaluateJs("document.getElementById('nativeStatus').textContent='پل بومی TodaranAndroid متصل است. عملیات حساس فقط با تأیید کاربر انجام می‌شوند.'")
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    if (request.resources.all { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }) {
                        requestWithExplanation(arrayOf(Manifest.permission.RECORD_AUDIO),
                            "برای تشخیص فرمان صوتی، برنامه به میکروفون نیاز دارد. صدا فقط پس از شروع قابلیت صوتی دریافت می‌شود."
                        ) { request.grant(request.resources) }
                    } else request.deny()
                }
            }
        }
        webView.addJavascriptInterface(TodaranAndroidBridge(), "TodaranAndroid")
        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")
    }

    private fun handleNavigation(url: String): Boolean {
        if (url == "file:///android_asset/index.html" || url.startsWith("file:///android_asset/")) return false
        if (url.startsWith("intent:")) {
            try {
                val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                if (intent.resolveActivity(packageManager) != null) startActivity(intent)
                else showMessage("برنامهٔ مقصد روی گوشی پیدا نشد.")
            } catch (_: Exception) { showMessage("بازکردن برنامهٔ مقصد ممکن نشد.") }
            return true
        }
        return true
    }

    private fun evaluateJs(script: String) {
        if (::webView.isInitialized) webView.post { webView.evaluateJavascript(script, null) }
    }
    private fun showMessage(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }

    private fun getLaunchableApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            packageManager.queryIntentActivities(intent, 0)
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    val label = info.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                    if (label.isBlank()) null else pkg to label
                }
                .distinctBy { it.first }
                .sortedBy { it.second.lowercase(Locale.ROOT) }
        } catch (_: Exception) { emptyList() }
    }

    private fun installedAppsJson(): String {
        val array = JSONArray()
        val apps = launchableAppsCache ?: synchronized(this) {
            launchableAppsCache ?: getLaunchableApps().also { launchableAppsCache = it }
        }
        apps.forEach { (pkg, label) ->
            array.put(JSONObject().put("packageName", pkg).put("label", label))
        }
        return array.toString()
    }

    private fun launchInstalledApp(packageName: String): Boolean {
        val apps = launchableAppsCache ?: synchronized(this) {
            launchableAppsCache ?: getLaunchableApps().also { launchableAppsCache = it }
        }
        if (apps.none { it.first == packageName }) return false
        return try {
            val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
            true
        } catch (_: Exception) { false }
    }

    private fun requestWithExplanation(permissions: Array<String>, explanation: String, onGranted: () -> Unit) {
        val missing = permissions.distinct().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { onGranted(); return }
        if (pendingAction != null) { showMessage("یک درخواست مجوز دیگر در حال انجام است؛ کمی بعد دوباره تلاش کن."); return }
        AlertDialog.Builder(this).setTitle("اجازهٔ دسترسی لازم است").setMessage(explanation)
            .setNegativeButton("فعلاً نه", null)
            .setPositiveButton("ادامه و نمایش مجوز اندروید") { _, _ ->
                pendingAction = onGranted
                requestPermissions(missing.toTypedArray(), PERMISSION_REQUEST)
            }.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION_REQUEST) return
        val action = pendingAction
        pendingAction = null
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) action?.invoke()
        else showMessage("مجوز لازم تأیید نشد؛ این عملیات انجام نشد. می‌توانی بعداً از تنظیمات برنامه اقدام کنی.")
    }

    private fun requestAllOptionalPermissions() {
        val requested = mutableListOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
            Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            requested += Manifest.permission.BLUETOOTH_SCAN
            requested += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) requested += Manifest.permission.NEARBY_WIFI_DEVICES
        requestWithExplanation(requested.toTypedArray(),
            "این فهرست شامل دسترسی مخاطبین برای جست‌وجوی نام، تلفن برای تماس مستقیم پس از تأیید، میکروفون برای فرمان صوتی، و دسترسی دستگاه‌های نزدیک برای اسکن بلوتوث/وای‌فای است. فقط مواردی را که واقعاً لازم داری در پنجرهٔ رسمی اندروید تأیید کن. پیامک با بازکردن برنامهٔ پیامک انجام می‌شود و مجوز ارسال خودکار SMS درخواست نمی‌شود."
        ) { showMessage("مجوزهای انتخاب‌شده تأیید شدند.") }
    }

    private fun normalize(value: String): String {
        var s = Normalizer.normalize(value, Normalizer.Form.NFD)
        s = s.replace(Regex("\\p{Mn}+"), "").replace('ي', 'ی').replace('ك', 'ک')
            .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3').replace('٤','4')
            .replace('٥','5').replace('٦','6').replace('٧','7').replace('٨','8').replace('٩','9')
            .replace('۰','0').replace('۱','1').replace('۲','2').replace('۳','3').replace('۴','4')
            .replace('۵','5').replace('۶','6').replace('۷','7').replace('۸','8').replace('۹','9')
        return s.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
    }
    private fun normalizePhone(value: String): String {
        val digits = normalize(value).filter { it.isDigit() || it == '+' }
        return if (digits.count { it == '+' } > 1) digits.replace("+", "") else digits
    }

    private fun findContactAndConfirm(name: String) {
        val wanted = normalize(name)
        if (wanted.isBlank()) { showMessage("نام مخاطب خالی است."); return }
        requestWithExplanation(arrayOf(Manifest.permission.READ_CONTACTS),
            "برای پیدا کردن مخاطبی که نامش را گفتی، Todaran AI باید فهرست مخاطبین را بخواند. فقط نام و شماره‌های مطابق جست‌وجو برای انتخاب تماس استفاده می‌شوند."
        ) {
            val matches = mutableListOf<Pair<String, String>>()
            try {
                val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
                contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE LOCALIZED ASC")?.use { cursor ->
                    val ni = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val pi = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cursor.moveToNext()) {
                        val display = cursor.getString(ni).orEmpty()
                        val number = cursor.getString(pi).orEmpty()
                        val n = normalize(display)
                        if (display.isNotBlank() && number.isNotBlank() && (n.contains(wanted) || wanted.contains(n))) matches.add(display to number)
                    }
                }
            } catch (_: Exception) { showMessage("خواندن مخاطبین ممکن نشد؛ دسترسی یا اطلاعات مخاطب در دسترس نیست."); return@requestWithExplanation }
            val unique = matches.distinctBy { normalize(it.first) + "|" + normalizePhone(it.second) }
            when (unique.size) {
                0 -> showMessage("مخاطب مشابهی پیدا نشد.")
                1 -> confirmCall(unique[0].first, unique[0].second)
                else -> AlertDialog.Builder(this).setTitle("کدام مخاطب؟")
                    .setItems(unique.map { it.first + " — " + it.second }.toTypedArray()) { _, which ->
                        confirmCall(unique[which].first, unique[which].second)
                    }.setNegativeButton("انصراف", null).show()
            }
        }
    }

    private fun confirmCall(name: String, number: String) {
        AlertDialog.Builder(this).setTitle("تأیید تماس")
            .setMessage("تماس با این مخاطب برقرار شود؟\n\nنام: $name\nشماره: $number")
            .setNegativeButton("لغو", null).setPositiveButton("تأیید تماس") { _, _ -> placeCall(number) }.show()
    }
    private fun confirmCallNumber(number: String) {
        val clean = normalizePhone(number)
        if (clean.length < 5) { showMessage("شماره واردشده معتبر به نظر نمی‌رسد."); return }
        AlertDialog.Builder(this).setTitle("تأیید تماس")
            .setMessage("با این شماره تماس گرفته شود؟\n\n" + clean)
            .setNegativeButton("لغو", null).setPositiveButton("تأیید تماس") { _, _ -> placeCall(clean) }.show()
    }
    private fun placeCall(number: String) {
        requestWithExplanation(arrayOf(Manifest.permission.CALL_PHONE),
            "برای برقراری تماس مستقیم، اندروید به مجوز تماس نیاز دارد. تماس فقط پس از تأیید قبلی نام و شماره انجام می‌شود."
        ) {
            try { startActivity(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + number))) }
            catch (_: Exception) { showMessage("اندروید اجازهٔ برقراری تماس مستقیم را نداد.") }
        }
    }

    private fun confirmSms(number: String, body: String) {
        val clean = normalizePhone(number)
        if (clean.length < 5 || body.isBlank()) { showMessage("شماره یا متن پیامک معتبر نیست."); return }
        AlertDialog.Builder(this).setTitle("تأیید پیامک")
            .setMessage("گیرنده: " + clean + "\n\nمتن پیام:\n" + body + "\n\nپس از تأیید، برنامهٔ پیامک با متن آماده باز می‌شود؛ برای ارسال نهایی باید دکمهٔ ارسال را در همان برنامه بزنی.")
            .setNegativeButton("لغو", null).setPositiveButton("تأیید و بازکردن پیامک") { _, _ ->
                try {
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + clean))
                    intent.putExtra("sms_body", body)
                    startActivity(intent)
                } catch (_: Exception) { showMessage("برنامهٔ پیامک برای این عملیات پیدا نشد.") }
            }.show()
    }

    private fun bluetoothPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun scanBluetoothDevices() {
        requestWithExplanation(bluetoothPermissions(),
            "برای جست‌وجوی دستگاه‌های بلوتوث کم‌مصرف (BLE) اطراف، اندروید به مجوز اسکن بلوتوث نیاز دارد. این مرحله فقط دستگاه‌های قابل مشاهده را فهرست می‌کند و آن‌ها را جفت یا متصل نمی‌کند."
        ) { startBluetoothScan() }
    }
    private fun startBluetoothScan() {
        try {
            val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            if (adapter == null) { showMessage("بلوتوث در این گوشی پشتیبانی نمی‌شود."); return }
            if (!adapter.isEnabled) {
                AlertDialog.Builder(this).setTitle("بلوتوث خاموش است")
                    .setMessage("برای اسکن دستگاه‌های BLE، بلوتوث باید روشن شود.")
                    .setNegativeButton("انصراف", null)
                    .setPositiveButton("روشن‌کردن") { _, _ ->
                        try { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                        catch (_: Exception) { showMessage("بازکردن درخواست روشن‌کردن بلوتوث ممکن نشد.") }
                    }.show()
                return
            }
            val scanner = adapter.bluetoothLeScanner
            if (scanner == null) { showMessage("اسکنر BLE در دسترس نیست."); return }
            if (bleScanning) { showMessage("اسکن بلوتوث در حال انجام است."); return }
            bleResults.clear()
            publishDevices("در حال اسکن دستگاه‌های BLE اطراف…", listOf("اسکن تا ۱۰ ثانیه ادامه دارد."))
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val device = result.device
                    val name = try { device.name ?: result.scanRecord?.deviceName ?: "بدون نام" } catch (_: SecurityException) { "نام در دسترس نیست" }
                    val address = try { device.address } catch (_: SecurityException) { "شناسه در دسترس نیست" }
                    bleResults[address] = name + " • RSSI " + result.rssi + " dBm • " + address
                }
                override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { onScanResult(0, it) } }
                override fun onScanFailed(errorCode: Int) {
                    bleScanning = false
                    publishDevices("اسکن بلوتوث ناموفق بود (کد " + errorCode + ").", emptyList())
                }
            }
            bleCallback = callback
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            bleScanning = true
            handler.postDelayed({
                stopBluetoothScan()
                val items = bleResults.values.toList()
                publishDevices(if (items.isEmpty()) "در این بازه دستگاه BLE قابل نمایشی پیدا نشد." else "دستگاه‌های BLE شناسایی‌شده: " + items.size, items)
            }, 10_000L)
        } catch (_: SecurityException) { showMessage("مجوز بلوتوث داده نشده است؛ اسکن انجام نشد.") }
        catch (_: Exception) { showMessage("شروع اسکن بلوتوث ممکن نشد.") }
    }
    private fun stopBluetoothScan() {
        val callback = bleCallback ?: return
        try {
            val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            adapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (_: Exception) { }
        bleScanning = false
        bleCallback = null
    }

    private fun scanWifiNetworks() {
        val permissions = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.NEARBY_WIFI_DEVICES
        requestWithExplanation(permissions.toTypedArray(),
            "برای نمایش شبکه‌های وای‌فای قابل مشاهده، اندروید دسترسی موقعیت مکانی/دستگاه‌های نزدیک و روشن‌بودن سرویس مکان را لازم می‌داند. برنامه فقط نتایج مجاز سیستم را می‌خواند و شبکه‌ای را تغییر نمی‌دهد."
        ) {
            try {
                val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                if (!wifi.isWifiEnabled) { showMessage("وای‌فای خاموش است؛ پنل رسمی وای‌فای باز می‌شود."); openWifiPanel(); return@requestWithExplanation }
                if (!wifiReceiverRegistered) {
                    val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                    if (Build.VERSION.SDK_INT >= 33) registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                    else registerReceiver(wifiReceiver, filter)
                    wifiReceiverRegistered = true
                }
                if (!wifi.startScan()) showMessage("اندروید اسکن تازه را نپذیرفت؛ محدودیت دفعات اسکن یا تنظیمات سیستم ممکن است مانع شده باشد.")
                else showMessage("درخواست اسکن وای‌فای ثبت شد؛ منتظر نتیجهٔ واقعی سیستم هستیم.")
            } catch (_: Exception) { showMessage("شروع اسکن وای‌فای ممکن نشد؛ مجوز یا وضعیت مکان را بررسی کن.") }
        }
    }
    private fun publishWifiResults() {
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val items = wifi.scanResults.map {
                (if (it.SSID.isNullOrBlank()) "شبکهٔ بدون نام" else it.SSID) +
                    " • قدرت " + it.level + " dBm • " + it.frequency + " MHz"
            }
            publishDevices(if (items.isEmpty()) "سیستم هیچ شبکهٔ قابل نمایشی برنگرداند." else "شبکه‌های وای‌فای قابل مشاهده: " + items.size, items)
        } catch (_: Exception) { showMessage("اندروید اجازهٔ خواندن نتایج وای‌فای را نداد.") }
    }

    private fun publishDevices(title: String, items: List<String>) {
        val array = JSONArray()
        items.forEach { array.put(it) }
        evaluateJs("window.onNativeDevices && window.onNativeDevices(" +
            JSONObject.quote(title) + ", JSON.parse(" + JSONObject.quote(array.toString()) + "))")
    }
    private fun openWifiPanel() {
        try {
            if (Build.VERSION.SDK_INT >= 29) startActivity(Intent(Settings.Panel.ACTION_WIFI))
            else startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
            catch (_: Exception) { showMessage("پنل تنظیمات وای‌فای در دسترس نیست.") }
        }
    }
    private fun openNfcSettings() {
        try { startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }
        catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            catch (_: Exception) { showMessage("تنظیمات NFC در این دستگاه در دسترس نیست.") }
        }
    }
    private fun startNfcScan() {
        val adapter = nfcAdapter
        if (adapter == null) { showMessage("این گوشی سخت‌افزار NFC ندارد."); return }
        if (!adapter.isEnabled) {
            AlertDialog.Builder(this).setTitle("NFC خاموش است")
                .setMessage("برای خواندن تگ، ابتدا NFC را در تنظیمات رسمی اندروید روشن کن.")
                .setNegativeButton("انصراف", null).setPositiveButton("بازکردن تنظیمات") { _, _ -> openNfcSettings() }.show()
            return
        }
        nfcRequested = true
        enableNfcReaderMode()
        showMessage("آمادهٔ خواندن؛ گوشی را به تگ NFC نزدیک کن.")
    }
    private fun enableNfcReaderMode() {
        val adapter = nfcAdapter ?: return
        if (!nfcRequested || !adapter.isEnabled) return
        try {
            adapter.enableReaderMode(this, this,
                NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                    NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V, null)
        } catch (_: Exception) { showMessage("فعال‌کردن NFC Reader Mode ممکن نشد.") }
    }
    override fun onTagDiscovered(tag: Tag) {
        val out = StringBuilder()
        out.append("شناسه: ").append(tag.id.joinToString("") { "%02X".format(it) })
        out.append("\nفناوری‌ها: ").append(tag.techList.joinToString(", "))
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            try {
                ndef.connect()
                val message = ndef.ndefMessage
                message?.records?.forEach { record ->
                    val uri = record.toUri()
                    if (uri != null) out.append("\nنشانی: ").append(uri)
                    else if (record.tnf == android.nfc.NdefRecord.TNF_WELL_KNOWN &&
                        record.type.contentEquals(android.nfc.NdefRecord.RTD_TEXT)) {
                        val payload = record.payload
                        if (payload.isNotEmpty()) {
                            val languageLength = payload[0].toInt() and 0x3F
                            val charset = if ((payload[0].toInt() and 0x80) != 0) Charsets.UTF_16 else Charsets.UTF_8
                            if (payload.size > 1 + languageLength) out.append("\nمتن: ")
                                .append(String(payload, 1 + languageLength, payload.size - 1 - languageLength, charset))
                        }
                    } else out.append("\nرکورد NDEF با نوع ").append(record.tnf).append(" خوانده شد.")
                }
                if (message == null) out.append("\nاین تگ پیام NDEF ندارد؛ فقط شناسه و فناوری‌ها خوانده شد.")
            } catch (_: Exception) { out.append("\nخواندن محتوای NDEF ممکن نشد؛ شناسهٔ تگ خوانده شد.") }
            finally { try { ndef.close() } catch (_: Exception) { } }
        } else out.append("\nاین تگ NDEF نیست؛ فقط شناسه و فناوری‌ها قابل گزارش بود.")
        nfcRequested = false
        val text = out.toString()
        runOnUiThread {
            try { nfcAdapter?.disableReaderMode(this) } catch (_: Exception) { }
            evaluateJs("window.onNfcTag && window.onNfcTag(" + JSONObject.quote(text) + ")")
        }
    }
    override fun onResume() { super.onResume(); enableNfcReaderMode() }
    override fun onPause() { try { nfcAdapter?.disableReaderMode(this) } catch (_: Exception) { }; super.onPause() }
    override fun onDestroy() {
        stopBluetoothScan()
        if (wifiReceiverRegistered) { try { unregisterReceiver(wifiReceiver) } catch (_: Exception) { }; wifiReceiverRegistered = false }
        if (::webView.isInitialized) { webView.removeJavascriptInterface("TodaranAndroid"); webView.destroy() }
        super.onDestroy()
    }
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    inner class TodaranAndroidBridge {
        @JavascriptInterface fun getInstalledApps(): String {
            return this@MainActivity.installedAppsJson()
        }
        @JavascriptInterface fun openInstalledApp(packageName: String): Boolean {
            return this@MainActivity.launchInstalledApp(packageName)
        }
        @JavascriptInterface fun callContactByNameWithConfirmation(name: String) { runOnUiThread { this@MainActivity.findContactAndConfirm(name) } }
        @JavascriptInterface fun callNumberWithConfirmation(number: String) { runOnUiThread { this@MainActivity.confirmCallNumber(number) } }
        @JavascriptInterface fun sendSmsWithConfirmation(number: String, body: String) { runOnUiThread { this@MainActivity.confirmSms(number, body) } }
        @JavascriptInterface fun scanBluetoothDevices() { this@MainActivity.runOnUiThread { this@MainActivity.scanBluetoothDevices() } }
        @JavascriptInterface fun scanWifiNetworks() { this@MainActivity.runOnUiThread { this@MainActivity.scanWifiNetworks() } }
        @JavascriptInterface fun startNfcScan() { this@MainActivity.runOnUiThread { this@MainActivity.startNfcScan() } }
        @JavascriptInterface fun openWifiPanel() { this@MainActivity.runOnUiThread { this@MainActivity.openWifiPanel() } }
        @JavascriptInterface fun openNfcSettings() { this@MainActivity.runOnUiThread { this@MainActivity.openNfcSettings() } }
        @JavascriptInterface fun requestRequiredPermissions() { this@MainActivity.runOnUiThread { this@MainActivity.requestAllOptionalPermissions() } }
    }
    companion object { private const val PERMISSION_REQUEST = 5201 }
}
