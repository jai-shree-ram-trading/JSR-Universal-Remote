package com.jsr.universalremote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.ConsumerIrManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URL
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
    val irAvailable = ir?.hasIrEmitter() == true

    fun scan() {
        tvs = emptyList()
        selected = null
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
                        Column(Modifier.padding(12.dp)) {
                            Text("Selected: ${tv.name}", style = MaterialTheme.typography.titleMedium)
                            Text("Network discovery found this service. Actual remote commands require the matching TV protocol and may require pairing on the TV.")
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "This version discovers network services. Power, volume and navigation controls will be enabled after the Panasonic model protocol is confirmed.",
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
                        "M-SEARCH * HTTP/1.1\\r\\n" +
                        "HOST: 239.255.255.250:1900\\r\\n" +
                        "MAN: \\"ssdp:discover\\"\\r\\n" +
                        "MX: 2\\r\\n" +
                        "ST: $st\\r\\n\\r\\n"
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
                            val label = server.ifBlank { st.ifBlank { "UPnP device" } }
                            handler.post {
                                onFound(TvDevice(label, "SSDP/UPnP • $st • ${location ?: ""}", host, port))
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
