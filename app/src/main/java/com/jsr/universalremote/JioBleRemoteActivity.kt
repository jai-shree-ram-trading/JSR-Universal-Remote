package com.jsr.universalremote

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class JioBleRemoteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val remote = remember { JioBleHidRemote(this) }
                var status by remember { mutableStateOf("Start the BLE remote, then put the Jio STB into Bluetooth remote pairing mode.") }
                var running by remember { mutableStateOf(false) }
                remote.onStatus = { status = it }
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { grants ->
                    val allowed = grants.values.all { it }
                    if (allowed) running = remote.start()
                    else status = "Bluetooth permissions were not granted."
                }
                DisposableEffect(Unit) { onDispose { remote.stop() } }
                Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("JSR • JIO BLE REMOTE", style = MaterialTheme.typography.headlineSmall)
                    Text("Experimental Bluetooth HID mode. Keep the phone near the STB.")
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 31) {
                                permissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT))
                            } else running = remote.start()
                        }
                    ) { Text(if (running) "Restart BLE Remote" else "Start BLE Remote") }
                    Text("After advertising starts, use the STB's Bluetooth remote pairing screen to search for “JIO BLE Remote”.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(Modifier.weight(1f))
                        Button(onClick = { remote.sendKey("Up") }) { Text("▲") }
                        Spacer(Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(modifier = Modifier.weight(1f), onClick = { remote.sendKey("Left") }) { Text("◀") }
                        Button(modifier = Modifier.weight(1f), onClick = { remote.sendKey("OK") }) { Text("OK") }
                        Button(modifier = Modifier.weight(1f), onClick = { remote.sendKey("Right") }) { Text("▶") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Spacer(Modifier.weight(1f))
                        Button(onClick = { remote.sendKey("Down") }) { Text("▼") }
                        Spacer(Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { remote.sendKey("Back") }) { Text("Back") }
                        OutlinedButton(modifier = Modifier.weight(1f), onClick = { remote.sendKey("Home") }) { Text("Home") }
                    }
                    Text("Note: first build is an interoperability test. Pairing, HID report acceptance and button mapping are not yet verified on JHSD200/JioOS 2.0.")
                }
            }
        }
    }
}
