package dev.aditya.mastercode

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.input.ImeAction
import java.io.File
import kotlin.concurrent.thread

// Shell Alpine Linux lokal lewat proot; tetap hidup saat pindah tab
// satu shell per repo, plus satu shell umum (repo kosong) untuk dashboard
class Shell(private val repo: String) {
    companion object {
        private val all = mutableMapOf<String, Shell>()
        private val setup = Any()
        fun of(repo: String) = all.getOrPut(repo) { Shell(repo) }
    }
    var out by mutableStateOf("Menyiapkan Linux...\n")
    private var proc: Process? = null
    private var starting = false

    @Synchronized private fun add(s: String) { out = (out + s.replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "")).takeLast(30000) }

    fun start(ctx: Context, token: String = "", branch: String = "") {
        if (starting || proc?.isAlive == true) return
        starting = true
        thread {
            try { val p = synchronized(setup) {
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
                val work = File(f, if (repo.isEmpty()) "workspace" else "repos/$repo").apply { mkdirs() }
                val inside = if (repo.isEmpty()) "/root/workspace" else "/root/repo"
                File(root, inside.drop(1)).mkdirs()
                val pb = ProcessBuilder(File(bin, "proot").path, "--link2symlink", "-0", "-r", root.path,
                    "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${work.path}:$inside", "-w", inside,
                    "/usr/bin/env", "-i", "HOME=/root", "TERM=dumb", "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "/bin/sh")
                pb.environment()["LD_LIBRARY_PATH"] = bin.path
                pb.environment()["PROOT_LOADER"] = File(bin, "loader").path
                pb.environment()["PROOT_TMP_DIR"] = ctx.cacheDir.path
                pb.redirectErrorStream(true).start()
                }
                proc = p
                add("Siap. Pasang paket: apk add git nodejs python3\n")
                thread {
                    val buf = CharArray(4096)
                    val r = p.inputStream.reader()
                    runCatching { while (true) { val n = r.read(buf); if (n < 0) break; add(String(buf, 0, n)) } }
                    add("\n[shell berhenti]\n")
                }
                if (repo.isNotEmpty()) {
                    // token hanya ada di environment shell, tidak ditulis ke file atau layar
                    send("export GH_TOKEN='$token'; command -v git >/dev/null || apk add git; git config --global credential.helper '!f(){ echo username=x-access-token; echo password=\$GH_TOKEN; };f'; [ -d .git ] || git clone https://github.com/$repo.git .; git checkout '$branch'", "siapkan $repo ($branch)")
                }
            } catch (e: Exception) { add("Gagal: ${e.message}\n") }
            starting = false
        }
    }

    fun send(c: String, label: String = c) {
        add("$ $label\n")
        thread { runCatching { proc!!.outputStream.apply { write("$c\n".toByteArray()); flush() } }.onFailure { add("Shell belum siap\n") } }
    }
    fun restart(ctx: Context, token: String, branch: String) { proc?.destroy(); proc = null; out = ""; start(ctx, token, branch) }
}

@Composable
fun Terminal(token: String = "", repo: String = "", branch: String = "") {
    val shell = remember(repo) { Shell.of(repo) }
    val ctx = LocalContext.current
    var cmd by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    val green = Color(0xFF3FB950)
    fun run() { if (cmd.trim() == "clear") shell.out = "" else shell.send(cmd); cmd = "" }
    LaunchedEffect(Unit) { shell.start(ctx.applicationContext, token, branch) }
    LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    Column(Modifier.fillMaxSize().background(Color(0xFF010409))) {
        Row(Modifier.fillMaxWidth().background(Panel).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(0xFFFF5F56, 0xFFFFBD2E, 0xFF27C93F).forEach { Box(Modifier.padding(end = 6.dp).size(10.dp).clip(CircleShape).background(Color(it))) }
            Text(repo.ifEmpty { "Terminal" }, Modifier.weight(1f), color = Muted, fontSize = 12.sp)
            Text("Restart", Modifier.clickable { shell.restart(ctx.applicationContext, token, branch) }, color = Muted, fontSize = 12.sp)
        }
        Text(shell.out, Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(10.dp), style = mono, color = Color(0xFFC9D1D9))
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("ls -la", "git status", "git pull", "clear").forEach { c -> TextButton({ cmd = c; run() }) { Text(c, style = mono) } }
        }
        Row(Modifier.padding(10.dp)) {
            Text("➜ ", color = green, style = mono)
            BasicTextField(cmd, { cmd = it }, Modifier.weight(1f), textStyle = mono.copy(color = Color.White), singleLine = true,
                cursorBrush = SolidColor(green), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { run() }))
        }
    }
}
