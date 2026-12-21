package dev.aditya.mastercode

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.concurrent.thread

// Shell Alpine Linux lokal lewat proot; tetap hidup saat pindah tab
object Shell {
    var out by mutableStateOf("Menyiapkan Linux...\n")
    private var proc: Process? = null
    private var starting = false

    @Synchronized private fun add(s: String) { out = (out + s.replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "")).takeLast(30000) }

    fun start(ctx: Context) {
        if (starting || proc?.isAlive == true) return
        starting = true
        thread {
            try {
                val f = ctx.filesDir
                val bin = File(f, "bin").apply { mkdirs() }
                for (n in listOf("proot", "loader", "libtalloc.so.2", "libandroid-shmem.so")) {
                    val t = File(bin, n)
                    if (!t.exists()) ctx.assets.open("bin/$n").use { i -> t.outputStream().use { i.copyTo(it) } }
                    t.setExecutable(true)
                }
                val root = File(f, "alpine")
                if (!File(f, ".ready").exists()) {
                    root.mkdirs()
                    val tar = File(f, "rootfs.tar.gz")
                    ctx.assets.open("rootfs.bin").use { i -> tar.outputStream().use { i.copyTo(it) } }
                    check(ProcessBuilder("tar", "-xzf", tar.path, "-C", root.path).inheritIO().start().waitFor() == 0) { "Ekstrak gagal" }
                    tar.delete()
                    File(root, "etc/resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
                    File(f, ".ready").createNewFile()
                }
                val work = File(f, "workspace").apply { mkdirs() }
                val pb = ProcessBuilder(File(bin, "proot").path, "--link2symlink", "-0", "-r", root.path,
                    "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${work.path}:/root/workspace", "-w", "/root/workspace",
                    "/usr/bin/env", "-i", "HOME=/root", "TERM=dumb", "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "/bin/sh")
                pb.environment()["LD_LIBRARY_PATH"] = bin.path
                pb.environment()["PROOT_LOADER"] = File(bin, "loader").path
                pb.environment()["PROOT_TMP_DIR"] = ctx.cacheDir.path
                val p = pb.redirectErrorStream(true).start()
                proc = p
                add("Siap. Pasang paket: apk add git nodejs python3\n")
                thread {
                    val buf = CharArray(4096)
                    val r = p.inputStream.reader()
                    runCatching { while (true) { val n = r.read(buf); if (n < 0) break; add(String(buf, 0, n)) } }
                    add("\n[shell berhenti]\n")
                }
            } catch (e: Exception) { add("Gagal: ${e.message}\n") }
            starting = false
        }
    }

    fun send(c: String) {
        add("$ $c\n")
        thread { runCatching { proc!!.outputStream.apply { write("$c\n".toByteArray()); flush() } }.onFailure { add("Shell belum siap\n") } }
    }
    fun restart(ctx: Context) { proc?.destroy(); proc = null; out = ""; start(ctx) }
}

@Composable
fun Terminal() {
    val ctx = LocalContext.current
    var cmd by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    LaunchedEffect(Unit) { Shell.start(ctx.applicationContext) }
    LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Column(Modifier.padding(8.dp)) {
        Text(Shell.out, Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), style = mono)
        Row {
            OutlinedTextField(cmd, { cmd = it }, Modifier.weight(1f), textStyle = mono, singleLine = true)
            TextButton({ Shell.send(cmd); cmd = "" }) { Text("Run") }
            TextButton({ Shell.restart(ctx.applicationContext) }) { Text("Restart") }
        }
    }
}
