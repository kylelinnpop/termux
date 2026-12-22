package id.tcc.app

import android.content.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private var torch = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val perms = mutableListOf("com.termux.permission.RUN_COMMAND")
        if (Build.VERSION.SDK_INT >= 33) perms += "android.permission.POST_NOTIFICATIONS"
        requestPermissions(perms.toTypedArray(), 1)
        setContent {
            val colors = if (isSystemInDarkTheme())
                darkColorScheme(primary = Color(0xFF4FD8EB), background = Color(0xFF0B1437), surface = Color(0xFF0B1437))
            else lightColorScheme(primary = Color(0xFF3355DD))
            MaterialTheme(colorScheme = colors) { App() }
        }
    }

    private fun open(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { Runner.status = "Tidak tersedia: ${e.message}" }
    }

    private fun flashlight() { try {
        val cm = getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        torch = !torch
        cm.setTorchMode(id, torch)
    } catch (e: Exception) { Runner.status = "Senter gagal: ${e.message}" } }

    @Composable
    private fun App() {
        var tab by remember { mutableStateOf(0) }
        var cmd by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        var scripts by remember { mutableStateOf(Store.scripts(this)) }
        var confirm by remember { mutableStateOf<String?>(null) }
        val clip = LocalClipboardManager.current
        fun run(c: String) {
            if (Runner.risky(c)) confirm = c else { Runner.run(this, c); tab = 1 }
        }
        fun update(list: List<Script>) { scripts = list; Store.save(this, list) }

        confirm?.let { c ->
            AlertDialog(onDismissRequest = { confirm = null },
                title = { Text("Command berisiko") }, text = { Text(c) },
                confirmButton = { TextButton({ confirm = null; Runner.run(this, c); tab = 1 }) { Text("Jalankan") } },
                dismissButton = { TextButton({ confirm = null }) { Text("Batal") } })
        }
        Scaffold(bottomBar = {
            NavigationBar {
                listOf("Scripts", "Terminal", "Alat").forEachIndexed { i, t ->
                    NavigationBarItem(tab == i, { tab = i }, icon = { Text(listOf("★", ">_", "⚙")[i]) }, label = { Text(t) })
                }
            }
        }) { pad ->
            Column(Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Status: ${Runner.status}", style = MaterialTheme.typography.titleMedium)
                when (tab) {
                    0 -> {
                        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nama script") })
                        OutlinedTextField(cmd, { cmd = it }, Modifier.fillMaxWidth(), label = { Text("Command, mis. python ~/bot.py") })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ run(cmd) }, enabled = !Runner.running) { Text("Run") }
                            OutlinedButton({
                                if (name.isNotBlank() && cmd.isNotBlank()) update(scripts.filter { it.name != name } + Script(name, cmd))
                            }) { Text("Simpan") }
                        }
                        scripts.forEach { s ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(s.name)
                                    Row {
                                        TextButton({ run(s.cmd) }) { Text("Run") }
                                        TextButton({ name = s.name; cmd = s.cmd }) { Text("Edit") }
                                        TextButton({ update(scripts - s) }) { Text("Hapus") }
                                    }
                                }
                            }
                        }
                        Text("Riwayat")
                        Store.history(this@MainActivity).take(8).forEach { h -> TextButton({ cmd = h }) { Text(h, maxLines = 1) } }
                    }
                    1 -> {
                        Row {
                            TextButton({ Runner.stop(this@MainActivity) }, enabled = Runner.running) { Text("Stop") }
                            TextButton({ clip.setText(AnnotatedString(Runner.output)) }) { Text("Salin") }
                            TextButton({ Runner.output = "" }) { Text("Bersihkan") }
                        }
                        var line by remember { mutableStateOf("") }
                        if (Runner.running) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(line, { line = it }, Modifier.weight(1f), label = { Text("Input untuk program") }, singleLine = true)
                            Button({ Runner.sendInput(line); line = "" }) { Text("Kirim") }
                        }
                        SelectionContainer {
                            Text(Runner.output, Modifier.fillMaxWidth().background(Color(0xFF050A1F)).padding(12.dp),
                                color = Color(0xFF9FF5FF), fontFamily = FontFamily.Monospace)
                        }
                    }
                    else -> {
                        Button({
                            if (!Settings.canDrawOverlays(this@MainActivity))
                                open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                            else startForegroundService(Intent(this@MainActivity, OverlayService::class.java))
                        }) { Text("Aktifkan overlay") }
                        OutlinedButton({ stopService(Intent(this@MainActivity, OverlayService::class.java)) }) { Text("Matikan overlay") }
                        Button({ flashlight() }) { Text("Senter") }
                        listOf("Wi-Fi" to Settings.ACTION_WIFI_SETTINGS, "Bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
                            "Lokasi" to Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Pengaturan" to Settings.ACTION_SETTINGS
                        ).forEach { (label, action) -> OutlinedButton({ open(Intent(action)) }) { Text(label) } }
                        Text("Baterai: ${getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%")
                        Text("Setup Termux (sekali saja):\n1. Pasang Termux dari F-Droid atau GitHub.\n2. Jalankan:\nmkdir -p ~/.termux && echo 'allow-external-apps=true' >> ~/.termux/termux.properties\n3. Tutup lalu buka lagi Termux.\n4. Beri izin \"Run commands in Termux\" di Info aplikasi ini > Izin.")
                    }
                }
            }
        }
    }
}
