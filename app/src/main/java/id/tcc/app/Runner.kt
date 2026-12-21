package id.tcc.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlin.concurrent.thread

data class Script(val name: String, val cmd: String)

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("tcc", Context.MODE_PRIVATE)
    fun scripts(c: Context): List<Script> {
        val a = JSONArray(prefs(c).getString("scripts", "[]"))
        return List(a.length()) { a.getJSONObject(it).run { Script(getString("n"), getString("c")) } }
    }
    fun save(c: Context, list: List<Script>) = prefs(c).edit().putString("scripts",
        JSONArray(list.map { JSONObject().put("n", it.name).put("c", it.cmd) }).toString()).apply()
    fun history(c: Context) = prefs(c).getString("history", "")!!.split('\u0001').filter { it.isNotBlank() }
    fun remember(c: Context, cmd: String) = prefs(c).edit().putString("history",
        (listOf(cmd) + history(c).filter { it != cmd }).take(20).joinToString("\u0001")).apply()
}

/** Output dikirim balik dari Termux lewat socket lokal agar tampil real-time. */
object Runner {
    var output by mutableStateOf("")
    var status by mutableStateOf("Siap")
    var running by mutableStateOf(false)
    var last = ""
    private var pid: Int? = null
    private val main = Handler(Looper.getMainLooper())
    private const val BASH = "/data/data/com.termux/files/usr/bin/bash"
    private val wrapper = """
        exec 3>/dev/tcp/127.0.0.1/$1 || exit 1
        echo $2 >&3
        export PYTHONUNBUFFERED=1
        set -m
        bash -c "$3" >&3 2>&1 </dev/null &
        echo "$2 P $!" >&3
        wait $!
        echo "$2 E $?" >&3
    """.trimIndent()

    fun risky(cmd: String) = Regex("""\brm\s+-\w*[rf]|\bmkfs|\bdd\s|\bsu\b|(curl|wget)[^|]*\|\s*(ba)?sh""").containsMatchIn(cmd)

    private fun send(c: Context, script: String, vararg args: String) {
        c.startForegroundService(Intent("com.termux.RUN_COMMAND")
            .setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", BASH)
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", script, "tcc", *args))
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true))
    }

    fun run(context: Context, cmd: String) {
        val c = context.applicationContext
        if (running || cmd.isBlank()) return
        if (c.checkSelfPermission("com.termux.permission.RUN_COMMAND") != PackageManager.PERMISSION_GRANTED) {
            status = "Izin RUN_COMMAND belum diberikan"; return
        }
        Store.remember(c, cmd)
        last = cmd; output = "$ $cmd\n"; status = "Running"; running = true; pid = null
        val start = System.currentTimeMillis()
        thread {
            val token = UUID.randomUUID().toString()
            var result = "Failed: koneksi terputus"
            try {
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                    server.soTimeout = 10000
                    send(c, wrapper, server.localPort.toString(), token, cmd)
                    server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        check(reader.readLine() == token) { "token tidak cocok" }
                        reader.forEachLine { line ->
                            val end = line.indexOf("$token E ")
                            if (line.startsWith("$token P ")) {
                                val id = line.substringAfterLast(' ').toIntOrNull()
                                main.post { pid = id }
                            } else if (end >= 0) {
                                if (end > 0) append(line.substring(0, end))
                                val code = line.substringAfterLast(' ')
                                val sec = (System.currentTimeMillis() - start) / 1000.0
                                result = (if (code == "0") "Completed" else "Failed") + " (exit $code, $sec dtk)"
                            } else append(line)
                        }
                    }
                }
            } catch (e: Exception) {
                result = "Failed: ${e.message}. Cek Termux terpasang dan allow-external-apps=true"
            }
            main.post { status = result; running = false }
        }
    }

    private fun append(line: String) = main.post { output = (output + line + "\n").takeLast(20000) }

    fun stop(c: Context) {
        val id = pid ?: return
        try { send(c, "kill -TERM -- -$id") } catch (e: Exception) { status = "Gagal stop: ${e.message}" }
    }
}
