package com.jsr.universalremote

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.hardware.ConsumerIrManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URL
import java.net.Socket
import java.net.HttpURLConnection
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class TvDevice(
    val name: String,
    val serviceType: String,
    val host: String?,
    val port: Int
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { JsrApp(this) }
    }
}

@Composable
private fun JsrApp(context: Context) {
    val discovery = remember { TvDiscovery(context) }
    val ir = remember { context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager }
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Starting nearby TV discovery…") }
    var tvs by remember { mutableStateOf(listOf<TvDevice>()) }
    var selected by remember { mutableStateOf<TvDevice?>(null) }
    var connectedHost by remember { mutableStateOf<String?>(null) }
    var controlPort by remember { mutableIntStateOf(55000) }
    var connecting by remember { mutableStateOf(false) }
    var jioNetworkStatus by remember { mutableStateOf("Jio connection not checked yet.") }
    var checkingJio by remember { mutableStateOf(false) }
    val irAvailable = ir?.hasIrEmitter() == true

    fun scan() {
        tvs = emptyList()
        selected = null
        connectedHost = null
        scanning = true
        status = "Searching this Wi-Fi network for compatible TV services…"
        discovery.start(
            onFound = { device ->
                tvs = (tvs + device).distinctBy { it.name + it.serviceType + it.host + it.port }
            },
            onFinished = {
                scanning = false
                status = if (tvs.isEmpty())
                    "Scan finished. No compatible service was advertised. This does not prove the TV is unsupported."
                else "Found ${tvs.size} network service(s). Select one to inspect it."
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) scan()
        else {
            scanning = false
            status = "Nearby Wi-Fi permission is needed to discover TVs. You can allow it in Android App permissions."
        }
    }

    fun requestScan() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else scan()
    }

    DisposableEffect(Unit) { onDispose { discovery.stop() } }
    LaunchedEffect(Unit) { requestScan() }

    MaterialTheme {
        Scaffold { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("JSR UNIVERSAL REMOTE", style = MaterialTheme.typography.headlineSmall)
                Text("Automatic TV Discovery • v0.4.0", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(12.dp))
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Connection status", style = MaterialTheme.typography.titleMedium)
                        Text(status)
                        Spacer(Modifier.height(4.dp))
                        Text("Phone IR blaster: " + if (irAvailable) "Available" else "Not detected")
                        Text("Phone and TV must be connected to the same Wi-Fi for network discovery.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { requestScan() },
                    enabled = !scanning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (scanning) "Searching…" else "Search again") }

                Spacer(Modifier.height(10.dp))
                if (scanning) {
                    CircularProgressIndicator()
                    Text("Searching for TV services…")
                }
                if (tvs.isEmpty() && !scanning) {
                    Text("No TV service found yet. Some Panasonic TVs do not advertise a discovery service; model-specific connection may still be possible.")
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(tvs) { tv ->
                            ElevatedCard(
                                onClick = { selected = tv },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(tv.name, style = MaterialTheme.typography.titleMedium)
                                    Text(tv.serviceType)
                                    Text("${tv.host ?: "Address pending"} : ${tv.port}")
                                    Text("Tap for details")
                                }
                            }
                        }
                    }
                }

                selected?.let { tv ->
                    Spacer(Modifier.height(8.dp))
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Selected: ${tv.name}", style = MaterialTheme.typography.titleMedium)
                            Text("IP: ${tv.host ?: "Not available"}")
                            val isJioDevice = tv.name.contains("Jio", ignoreCase = true) || tv.name.contains("JHSD200", ignoreCase = true) || tv.serviceType.contains("AccessTwine", ignoreCase = true)
                            val isRokuDevice = tv.name.contains("Roku", ignoreCase = true) || tv.serviceType.contains("_roku-ecp", ignoreCase = true)
                            if (isJioDevice) {
                                Text("Jio STB detected. Checking documented local-network control ports is the next safe step; JSR will not send guessed commands.")
                                Text(jioNetworkStatus)
                                Button(
                                    enabled = !checkingJio,
                                    onClick = {
                                        checkingJio = true
                                        jioNetworkStatus = "Checking Jio STB network ports…"
                                        Thread {
                                            val results = listOf(4445, 5775).map { port ->
                                                val open = try {
                                                    Socket().use { s -> s.connect(java.net.InetSocketAddress(tv.host, port), 1800) }
                                                    true
                                                } catch (_: Exception) { false }
                                                "$port: " + if (open) "reachable" else "not reachable"
                                            }
                                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                                checkingJio = false
                                                jioNetworkStatus = results.joinToString(" • ") + ". Port check only; command protocol still needs verification."
                                            }
                                        }.start()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(if (checkingJio) "Checking…" else "Check Jio connection") }
                                Button(
                                    onClick = {
                                        val launch = context.packageManager.getLaunchIntentForPackage("com.jio.home")
                                        if (launch != null) {
                                            context.startActivity(launch)
                                            status = "Opened JioHome. Select TV / STB Remote and choose this set-top box."
                                        } else {
                                            val store = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.jio.home"))
                                            context.startActivity(store)
                                            status = "JioHome is not installed. Opening its Play Store page."
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Open official JioHome remote") }
                                Text("In JioHome, open TV / STB Remote and follow its on-screen pairing steps. JSR will add direct Jio control after its protocol is verified.")
                            }
                            Button(
                                enabled = !connecting && connectedHost == null && tv.host != null && !isJioDevice,
                                onClick = {
                                    connecting = true
                                    if (isJioDevice) {
                                        status = "Use the official JioHome remote for this device."
                                        connecting = false
                                    } else {
                                    if (isRokuDevice) {
                                        connectedHost = tv.host
                                        status = "Roku ECP selected. Use the controls below; the TV must allow network control."
                                    } else {
                                    status = "Checking Panasonic control port 55000…"
                                    Thread {
                                        var openPort = 0
                                        for (port in listOf(55000, 56789)) {
                                            try {
                                                Socket().use { s -> s.connect(java.net.InetSocketAddress(tv.host, port), 1400) }
                                                openPort = port
                                                break
                                            } catch (_: Exception) {}
                                        }
                                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                                            connecting = false
                                            if (openPort == 55000) {
                                                connectedHost = tv.host
                                                controlPort = openPort
                                                status = "Panasonic VIERA control port is reachable. Try a remote button."
                                            } else if (openPort == 56789) {
                                                status = "TV port 56789 is reachable (possible Vestel platform); this build's Panasonic NRC controls may not work."
                                            } else {
                                                status = "No supported Panasonic control port responded. TV may need Network Control enabled, or use a different protocol."
                                            }
                                        }
                                    }.start()
                                    }
                                    }
                                }
                            ) { Text(if (connecting) "Checking…" else if (isRokuDevice) "Use Roku Remote" else "Connect to TV") }
                            if (connectedHost == tv.host && isRokuDevice) {
                                Text("Roku network remote", color = MaterialTheme.colorScheme.primary)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { sendRokuKey(tv.host!!, "Power", context) }) { Text("Power") }
                                    Button(onClick = { sendRokuKey(tv.host!!, "VolumeUp", context) }) { Text("Vol +") }
                                    Button(onClick = { sendRokuKey(tv.host!!, "VolumeDown", context) }) { Text("Vol −") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { sendRokuKey(tv.host!!, "Home", context) }) { Text("Home") }
                                    OutlinedButton(onClick = { sendRokuKey(tv.host!!, "Back", context) }) { Text("Back") }
                                    OutlinedButton(onClick = { sendRokuKey(tv.host!!, "Select", context) }) { Text("OK") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { sendRokuKey(tv.host!!, "Up", context) }) { Text("▲") }
                                    OutlinedButton(onClick = { sendRokuKey(tv.host!!, "Left", context) }) { Text("◀") }
                                    OutlinedButton(onClick = { sendRokuKey(tv.host!!, "Right", context) }) { Text("▶") }
                                    OutlinedButton(onClick = { sendRokuKey(tv.host!!, "Down", context) }) { Text("▼") }
                                }
                            }
                            if (connectedHost == tv.host && !isRokuDevice) {
                                Text("Connected to Panasonic NRC", color = MaterialTheme.colorScheme.primary)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { sendPanasonicKey(tv.host!!, "NRC_POWER-ONOFF", context) }) { Text("Power") }
                                    Button(onClick = { sendPanasonicKey(tv.host!!, "NRC_VOLUP-ONOFF", context) }) { Text("Vol +") }
                                    Button(onClick = { sendPanasonicKey(tv.host!!, "NRC_VOLDOWN-ONOFF", context) }) { Text("Vol −") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_MUTE-ONOFF", context) }) { Text("Mute") }
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_CH_UP-ONOFF", context) }) { Text("CH +") }
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_CH_DOWN-ONOFF", context) }) { Text("CH −") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_UP-ONOFF", context) }) { Text("▲") }
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_ENTER-ONOFF", context) }) { Text("OK") }
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_DOWN-ONOFF", context) }) { Text("▼") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_LEFT-ONOFF", context) }) { Text("◀") }
                                    OutlinedButton(onClick = { sendPanasonicKey(tv.host!!, "NRC_RIGHT-ONOFF", context) }) { Text("▶") }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Some newer Panasonic TVs require PIN-based encrypted pairing; this version supports classic VIERA NRC where enabled.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

private class TvDiscovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val types = listOf(
        "_googlecast._tcp.",
        "_airplay._tcp.",
        "_androidtvremote._tcp.",
        "_roku-ecp._tcp.",
        "_http._tcp."
    )
    private var finish: (() -> Unit)? = null
    private var remaining = 0
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var ssdpRunning = false
    private var ssdpThread: Thread? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val timeout = Runnable { stop(); finish?.invoke(); finish = null }

    fun start(onFound: (TvDevice) -> Unit, onFinished: () -> Unit) {
        stop()
        finish = onFinished
        remaining = types.size
        try {
            multicastLock = wifi.createMulticastLock("jsr-tv-discovery").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) { }

        types.forEach { serviceType ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) {}
                override fun onServiceFound(service: NsdServiceInfo) {
                    try {
                        nsd.resolveService(service, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                onFound(TvDevice(info.serviceName, info.serviceType, info.host?.hostAddress, info.port))
                            }
                        })
                    } catch (_: Exception) {}
                }
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onDiscoveryStopped(type: String) { completeOne() }
                override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                    try { nsd.stopServiceDiscovery(this) } catch (_: Exception) {}
                    completeOne()
                }
                override fun onStopDiscoveryFailed(type: String, errorCode: Int) {}
            }
            listeners += listener
            try { nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
            catch (_: Exception) { completeOne() }
        }
        startSsdpSearch(onFound)
        handler.postDelayed(timeout, 12_000)
    }


    private fun startSsdpSearch(onFound: (TvDevice) -> Unit) {
        ssdpRunning = true
        ssdpThread = Thread {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { soTimeout = 900 }
                val target = InetAddress.getByName("239.255.255.250")
                val searchTargets = listOf(
                    "ssdp:all",
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "urn:schemas-upnp-org:device:MediaServer:1"
                )
                searchTargets.forEach { st ->
                    val request = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: $st\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII)
                    socket.send(DatagramPacket(request, request.size, target, 1900))
                }
                val deadline = System.currentTimeMillis() + 6500
                val buffer = ByteArray(8192)
                while (ssdpRunning && System.currentTimeMillis() < deadline) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val response = String(packet.data, 0, packet.length, Charsets.ISO_8859_1)
                        val location = response.lineSequence()
                            .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                            ?.substringAfter(":")?.trim()
                        val server = response.lineSequence()
                            .firstOrNull { it.startsWith("SERVER:", ignoreCase = true) }
                            ?.substringAfter(":")?.trim().orEmpty()
                        val st = response.lineSequence()
                            .firstOrNull { it.startsWith("ST:", ignoreCase = true) }
                            ?.substringAfter(":")?.trim().orEmpty()
                        val host = try { location?.let { URL(it).host } } catch (_: Exception) { null }
                        val port = try {
                            location?.let { URL(it).port.takeIf { p -> p > 0 } }
                                ?: location?.let { URL(it).defaultPort } ?: 0
                        } catch (_: Exception) { 0 }
                        if (host != null) {
                            // Some Jio STBs advertise themselves as an Android AccessTwine DMS.
                            // Read the UPnP description to get a better device identity.
                            var description = ""
                            try {
                                if (location != null) {
                                    val conn = URL(location).openConnection()
                                    conn.connectTimeout = 1800
                                    conn.readTimeout = 1800
                                    description = conn.getInputStream().bufferedReader().use { it.readText() }
                                }
                            } catch (_: Exception) { }
                            fun xmlValue(tag: String): String? =
                                Regex("(?is)<$tag[^>]*>(.*?)</$tag>").find(description)
                                    ?.groupValues?.getOrNull(1)?.trim()
                                    ?.replace("&amp;", "&")?.replace("&lt;", "<")?.replace("&gt;", ">")
                            val friendly = xmlValue("friendlyName")
                            val model = xmlValue("modelName")
                            val identity = listOfNotNull(friendly, model, server, st)
                                .joinToString(" ")
                            val isJio = identity.contains("JHSD200", ignoreCase = true) ||
                                identity.contains("Jio", ignoreCase = true) ||
                                identity.contains("AccessTwine", ignoreCase = true)
                            val label = if (isJio) "Jio Set-Top Box" else
                                (friendly ?: server.ifBlank { st.ifBlank { "UPnP device" } })
                            val service = if (isJio) "Jio STB • SSDP/UPnP • $st" else
                                "SSDP/UPnP • $st • ${location ?: ""}"
                            handler.post {
                                onFound(TvDevice(label, service, host, port))
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // Continue listening until the discovery window ends.
                    }
                }
            } catch (_: Exception) {
                // SSDP may be blocked; mDNS discovery remains available.
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }.apply { name = "JSR-SSDP-Discovery"; isDaemon = true; start() }
    }

    private fun completeOne() {
        remaining--
        if (remaining <= 0) {
            handler.removeCallbacks(timeout)
            releaseMulticast()
            finish?.invoke()
            finish = null
        }
    }

    private fun releaseMulticast() {
        try { multicastLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        multicastLock = null
    }

    fun stop() {
        ssdpRunning = false
        try { ssdpThread?.interrupt() } catch (_: Exception) {}
        ssdpThread = null
        handler.removeCallbacks(timeout)
        listeners.toList().forEach { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
        listeners.clear()
        releaseMulticast()
    }
}


private fun sendPanasonicKey(host: String, key: String, context: Context) {
    Thread {
        var result = "Command sent."
        try {
            val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:X_SendKey xmlns:u="urn:panasonic-com:service:p00NetworkControl:1"><X_KeyEvent>$key</X_KeyEvent></u:X_SendKey></s:Body>
</s:Envelope>"""
            val conn = (URL("http://$host:55000/nrc/control_0").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.connectTimeout = 2500
            conn.readTimeout = 2500
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPACTION", "\"urn:panasonic-com:service:p00NetworkControl:1#X_SendKey\"")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            result = if (code in 200..299) "TV accepted command: $key" else "TV returned HTTP $code. It may require pairing or a different protocol."
            conn.disconnect()
        } catch (e: Exception) {
            result = "Command failed: ${e.message ?: "connection error"}"
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context, result, android.widget.Toast.LENGTH_SHORT).show()
        }
    }.start()
}


private fun sendRokuKey(host: String, key: String, context: Context) {
    Thread {
        val result = try {
            val conn = (URL("http://$host:8060/keypress/$key").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.connectTimeout = 2500
            conn.readTimeout = 2500
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) "Roku accepted: $key" else "Roku returned HTTP $code"
        } catch (e: Exception) { "Roku command failed: ${e.message ?: "connection error"}" }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context, result, android.widget.Toast.LENGTH_SHORT).show()
        }
    }.start()
}
