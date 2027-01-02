package com.sr71.mobile

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.*
import android.os.*
import android.provider.MediaStore
import android.util.Base64
import android.view.WindowManager
import android.webkit.*
import android.widget.Toast
import java.io.*
import java.net.*
import kotlin.concurrent.thread
import com.sr71.diagnostics.SourceWire

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val prefs by lazy { getSharedPreferences("monitor", MODE_PRIVATE) }
    @Volatile private var epoch = 0
    @Volatile private var socket: Socket? = null
    private var endpoint = ""
    private var code = ""
    private var foreground = false
    private var ready = false
    private var automatic = true
    @Volatile private var server: ServerSocket? = null
    @Volatile private var candidate = ""
    @Volatile private var pairingCode = ""
    private val readerLock = Any()
    @Volatile private var previewWanted=false
    @Volatile private var previewRequest=0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = 0xff07151f.toInt()
        window.navigationBarColor = window.statusBarColor
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web = WebView(this)
        web.setBackgroundColor(window.statusBarColor)
        web.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (!ready) {
                    ready = true
                    if (foreground && automatic) startAuto()
                }
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        web.addJavascriptInterface(Bridge(), "Monitor")
        setContentView(web)
        web.loadDataWithBaseURL("https://radar.invalid/", assets.open("radar.html").bufferedReader().use { it.readText() }, "text/html", "utf-8", null)
    }

    private fun wifi(destination: InetAddress? = null): Network? {
        val cm = getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.firstOrNull { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                (destination == null || cm.getLinkProperties(net)?.routes?.any { route ->
                    !route.isDefaultRoute && !route.hasGateway() && route.matches(destination)
                } == true)
        }
    }
    inner class Bridge {
        @JavascriptInterface fun preview(show:Boolean) {
            previewWanted=show
            previewRequest++
        }
        @JavascriptInterface fun simulation(index: Int): String {
            if (index !in 0..3) return "[]"
            return assets.open("scene$index.sr71").use { replay(it) }
        }
        @JavascriptInterface fun gateway(): String {
            val net = wifi()
            val route = net?.let { getSystemService(ConnectivityManager::class.java).getLinkProperties(it) }
                ?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
            return route?.hostAddress ?: prefs.getString("host","").orEmpty()
        }
        @JavascriptInterface fun autoConnect(forget: Boolean) = runOnUiThread {
            stopReader()
            if (forget) prefs.edit().remove("pairedPC").remove("pairToken").apply()
            automatic = true
            code = ""
            candidate = ""
            pairingCode = ""
            if (foreground) startAuto()
        }
        @JavascriptInterface fun pair(id: String, pin: String) = runOnUiThread {
            if (automatic && candidate == id && pin.matches(Regex("[0-9]{8}"))) pairingCode = pin
        }
        @JavascriptInterface fun connect(ip: String, pin: String) = runOnUiThread {
            automatic = false
            stopReader()
            endpoint = ip
            code = pin
            prefs.edit().putString("host",ip).apply()
            if (foreground) listen()
        }
        @JavascriptInterface fun disconnect() = runOnUiThread { automatic = false; code = ""; pairingCode = ""; stopReader() }
        @JavascriptInterface fun buzz() {
            getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        @JavascriptInterface fun save(data: String) {
            if (data.length > 6_000_000 || !data.startsWith("data:image/png;base64,")) return
            val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            var item: Uri? = null
            val ok = runCatching {
                val info = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "SR71_" + System.currentTimeMillis() + ".png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SR71")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val u = requireNotNull(contentResolver.insert(uri,info))
                item = u
                requireNotNull(contentResolver.openOutputStream(u)).use { it.write(Base64.decode(data.substringAfter(','), Base64.DEFAULT)) }
                info.clear()
                info.put(MediaStore.Images.Media.IS_PENDING, 0)
                check(contentResolver.update(u,info,null,null) == 1)
            }.isSuccess
            if (!ok) item?.let { runCatching { contentResolver.delete(it,null,null) } }
            runOnUiThread { Toast.makeText(this@MainActivity, if(ok) "已保存到相册 · SR71" else "图片保存失败", Toast.LENGTH_SHORT).show() }
        }
    }
    private fun stopReader() {
        synchronized(readerLock) {
            epoch++
            val old = socket
            val listener = server
            socket = null
            server = null
            thread {
                runCatching { listener?.close() }
                runCatching { old?.close() }
            }
        }
    }
    private fun readFrames(input: DataInputStream, token: Int, reader:FrameReader=FrameReader(), direct:OutputStream?=null) {
        var subscribed=false
        var request=previewRequest
        var lastRequest=0L
        while (epoch == token) {
            val frame = reader.read(input, SystemClock.elapsedRealtime())
            val ack=frame.sources?.drive?.subscribed
            val retry=ack!=null && (ack==1)!=previewWanted && SystemClock.elapsedRealtime()-lastRequest>=1000L
            if (frame.sources!=null && direct!=null && (previewWanted!=subscribed || request!=previewRequest || retry)) {
                request=previewRequest
                subscribed=previewWanted
                direct.write(if(subscribed) SourceWire.PREVIEW else SourceWire.PAUSE)
                direct.flush()
                lastRequest=SystemClock.elapsedRealtime()
            }
            val packet = frame.asJson()
            val received = SystemClock.elapsedRealtime()
            runOnUiThread {
                val delay=SystemClock.elapsedRealtime()-received
                if (token == epoch && delay < 500)
                    web.evaluateJavascript("acceptFrame(" + packet + ","+delay+")",null)
            }
        }
    }
    private fun savedPair(): HotspotReceiver.Pairing? {
        val id = prefs.getString("pairedPC",null) ?: return null
        val token = prefs.getString("pairToken",null) ?: return null
        return HotspotReceiver.Pairing(id,Base64.decode(token,Base64.NO_WRAP))
    }
    private fun startAuto() {
        val token = ++epoch
        fun show(js: String) = runOnUiThread { if (epoch == token) web.evaluateJavascript(js,null) }
        show("waitingForPC()")
        thread(isDaemon=true, name="HotspotReceiver") {
            while (epoch == token) {
                try {
                    ServerSocket().use { listener ->
                        synchronized(readerLock) {
                            if (token != epoch) return@thread
                            server = listener
                        }
                        listener.reuseAddress = true
                        listener.bind(InetSocketAddress(HotspotReceiver.PORT),2)
                        while (epoch == token) {
                            val incoming = listener.accept()
                            incoming.use peer@{ s ->
                                if (!s.localAddress.isSiteLocalAddress || !s.inetAddress.isSiteLocalAddress) return@peer
                                synchronized(readerLock) {
                                    if (token != epoch) return@thread
                                    socket = s
                                }
                                try {
                                    s.soTimeout = 5500
                                    HotspotReceiver.receive(s,savedPair(),candidate,pairingCode,{ pair ->
                                        synchronized(readerLock) {
                                            if (token != epoch) throw IOException("Closed")
                                            check(prefs.edit().putString("pairedPC",pair.identity)
                                                .putString("pairToken",Base64.encodeToString(pair.token,Base64.NO_WRAP)).commit())
                                            pairingCode = ""
                                        }
                                    }) { input ->
                                        show("pairedPC()")
                                        readFrames(input,token)
                                    }
                                } catch (e: HotspotReceiver.NeedPair) {
                                    synchronized(readerLock) {
                                        if (token != epoch) return@thread
                                        if (e.rejected || candidate != e.identity) pairingCode = ""
                                        candidate = e.identity
                                    }
                                    show("needPair('" + e.identity + "'," + e.rejected + ")")
                                } catch (_: HotspotReceiver.WrongPC) {
                                    show("lost('电脑标识不匹配 · 如需更换请先解除配对')")
                                } catch (_: HotspotReceiver.ResetRequired) {
                                    show("lost('请在电脑点重置配对，再重新配对')")
                                } catch (_: Exception) {
                                    show("lost('等待电脑自动重连')")
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    if (epoch == token) {
                        show("lost('自动连接暂不可用 · 正在重试')")
                        Thread.sleep(1000)
                    }
                }
            }
        }
    }
    private fun listen() {
        val host = endpoint
        val pin = code
        val token = ++epoch
        fun show(js: String) = runOnUiThread { if(epoch == token) web.evaluateJavascript(js, null) }
        thread(isDaemon=true, name="RadarReader") {
            val addr = runCatching {
                require(host.matches(Regex("[0-9]{1,3}([.][0-9]{1,3}){3}")))
                val bytes = host.split('.').map { it.toInt().also { n -> require(n in 0..255) }.toByte() }.toByteArray()
                InetAddress.getByAddress(bytes).also { require(it.isSiteLocalAddress) }
            }.getOrNull()
            if (addr == null) { show("lost('请填写局域网 IPv4 地址')"); return@thread }
            while (epoch == token) {
                try {
                    // A phone hosting the hotspot has a local tethering route, often no Wi-Fi client Network.
                    (wifi(addr)?.socketFactory?.createSocket() ?: Socket()).use { s ->
                        if (epoch != token) return@thread
                        socket = s
                        s.soTimeout = 1800
                        s.connect(InetSocketAddress(addr,38771), 2500)
                        val input = DataInputStream(BufferedInputStream(s.getInputStream()))
                        val reader = FrameReader()
                        if (!reader.login(input, s.getOutputStream(), pin)) {
                            show("lost('连接码错误，请重新连接')")
                            return@thread
                        }
                        reader.requestLabels(s.getOutputStream())
                        val direct=s.getOutputStream()
                        // Prefix is ignored by 1.5.17. New boards return travel and preview state.
                        direct.write(SourceWire.PAUSE)
                        direct.write(SourceWire.STATUS)
                        direct.flush()
                        readFrames(input, token, reader, direct)
                    }
                } catch (_: Exception) {
                    show("lost('连接中断 · 正在重试')")
                    Thread.sleep(1600)
                }
            }
        }
    }
    override fun onStart() {
        super.onStart()
        foreground = true
        if (automatic && ready) startAuto() else if (code.isNotEmpty()) listen()
    }
    override fun onStop() {
        foreground = false
        stopReader()
        web.evaluateJavascript("lost('已暂停')",null)
        super.onStop()
    }
    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
