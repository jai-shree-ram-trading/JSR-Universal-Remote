package com.jsr.universalremote

import android.content.Context
import android.hardware.ConsumerIrManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
    var status by remember { mutableStateOf("Ready. Phone and TV should be on the same Wi-Fi.") }
    var tvs by remember { mutableStateOf(listOf<TvDevice>()) }
    var selected by remember { mutableStateOf<TvDevice?>(null) }
    val irAvailable = ir?.hasIrEmitter() == true

    DisposableEffect(Unit) { onDispose { discovery.stop() } }

    MaterialTheme {
        Scaffold { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("JSR UNIVERSAL REMOTE", style = MaterialTheme.typography.headlineSmall)
                Text("All-TV Edition • v0.2.0", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(12.dp))
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Connection status", style = MaterialTheme.typography.titleMedium)
                        Text(status)
                        Text("Phone IR blaster: " + if (irAvailable) "Available" else "Not detected")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        tvs = emptyList()
                        scanning = true
                        status = "Scanning local Wi-Fi for compatible TV services..."
                        discovery.start(
                            onFound = { device ->
                                tvs = (tvs + device).distinctBy { it.name + it.serviceType + it.host }
                            },
                            onFinished = {
                                scanning = false
                                status = if (tvs.isEmpty())
                                    "Scan complete. No advertised TV service found on this network."
                                else "Found ${tvs.size} service(s). Select a TV to view compatibility."
                            }
                        )
                    },
                    enabled = !scanning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (scanning) "Scanning..." else "Scan for TVs") }

                Spacer(Modifier.height(10.dp))
                if (tvs.isEmpty()) {
                    Text("Discovered TVs will appear here. Some TVs do not advertise discovery services.")
                } else {
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(tvs) { tv ->
                            ElevatedCard(onClick = { selected = tv }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(tv.name, style = MaterialTheme.typography.titleMedium)
                                    Text(tv.serviceType)
                                    Text("${tv.host ?: "Address pending"} : ${tv.port}")
                                    Text("Tap to select")
                                }
                            }
                        }
                    }
                }

                selected?.let { tv ->
                    Spacer(Modifier.height(8.dp))
                    ElevatedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Selected: ${tv.name}", style = MaterialTheme.typography.titleMedium)
                            Text("Discovery found this device/service; pairing and commands are not yet enabled for this protocol.")
                            Text("TV control requires the matching brand protocol and, often, first-time approval on the TV.")
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text("Remote controls are shown as a roadmap only; this build does not yet send TV commands.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private class TvDiscovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val types = listOf(
        "_googlecast._tcp.",
        "_airplay._tcp.",
        "_androidtvremote._tcp.",
        "_roku-ecp._tcp.",
        "_http._tcp."
    )
    private var completed = 0
    private var finish: (() -> Unit)? = null

    fun start(onFound: (TvDevice) -> Unit, onFinished: () -> Unit) {
        stop()
        completed = 0
        finish = onFinished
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
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            stop()
            finish?.invoke()
            finish = null
        }, 10_000)
    }

    private fun completeOne() {
        completed++
        if (completed >= types.size) {
            finish?.invoke()
            finish = null
        }
    }

    fun stop() {
        listeners.toList().forEach { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
        listeners.clear()
    }
}
