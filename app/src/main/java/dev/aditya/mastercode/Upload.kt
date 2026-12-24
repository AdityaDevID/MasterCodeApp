package dev.aditya.mastercode

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as D
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.ZipInputStream

internal class Up(val path: String, val read: () -> ByteArray)
private const val MAX = 40 * 1024 * 1024
private val IGNORED = setOf("node_modules", ".next", ".git", ".vercel", ".DS_Store")

private fun nameOf(ctx: Context, uri: Uri) = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"

private fun bytes(ctx: Context, uri: Uri) = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }

private fun walk(ctx: Context, tree: Uri, id: String, prefix: String, out: MutableList<Up>) {
    val cols = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE)
    ctx.contentResolver.query(D.buildChildDocumentsUriUsingTree(tree, id), cols, null, null, null)?.use {
        while (it.moveToNext()) {
            val child = it.getString(0)
            val n = it.getString(1)
                        if (it.getString(2) == D.Document.MIME_TYPE_DIR) walk(ctx, tree, child, "$prefix$n/", out)
            else out += Up(prefix + n) { bytes(ctx, D.buildDocumentUriUsingTree(tree, child)) }
        }
    }
}

private fun unzip(ctx: Context, uri: Uri): List<Up> {
    val files = mutableListOf<Pair<String, ByteArray>>()
    var total = 0
    ZipInputStream(ctx.contentResolver.openInputStream(uri)!!).use { z ->
        while (true) {
            val e = z.nextEntry ?: break
            val parts = e.name.split('/')
            if (e.isDirectory || ".." in parts ) continue
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = z.read(buf); if (n < 0) break
                total += n
                check(total <= MAX) { "Isi ZIP lebih dari 40 MB" }
                out.write(buf, 0, n)
            }
            files += e.name to out.toByteArray()
        }
    }
    val top = files.firstOrNull()?.first?.substringBefore('/', "") ?: ""
    val strip = if (top.isNotEmpty() && files.all { it.first.startsWith("$top/") }) top.length + 1 else 0
    return files.map { (p, b) -> Up(p.drop(strip)) { b } }
}

private suspend fun <T> retry(block: suspend () -> T): T {
    for (i in 1..3) try { return block() }
    catch (e: java.io.IOException) { delay(i * 3000L) }
    catch (e: ApiError) { if (e.code != 429 && e.code < 500 && !e.message.orEmpty().contains("rate limit", true)) throw e; delay(i * 3000L) }
    return block()
}

private fun blobSha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-1")
    .apply { update("blob ${b.size}\u0000".toByteArray()) }.digest(b).joinToString("") { "%02x".format(it) }

private suspend fun commit(api: Api, s: GitState, all: List<Up>, title: String, sync: Boolean, includeAll: Boolean,
                           ask: suspend (String) -> Boolean, progress: (String) -> Unit): String {
    var files = if (includeAll) all else all.filter { f -> f.path.split('/').none { it in IGNORED } }
    val secrets = files.filter { val n = it.path.substringAfterLast('/'); n == ".env" || n.startsWith(".env.") }
    if (secrets.isNotEmpty() && !ask("File rahasia terdeteksi: ${secrets.joinToString { it.path }}. Tetap upload? (Tidak = dilewati)")) files = files - secrets.toSet()
    check(files.isNotEmpty()) { "Tidak ada file yang bisa di-upload" }
    if (files.size > 300 && !ask("${files.size} file bisa kena rate limit GitHub. Lanjut?")) return "Dibatalkan"
    val r = "/repos/${s.repo}"
    val dir = if (s.path.isEmpty()) "" else "${s.path}/"
    val branch = s.branch.ifEmpty { JSONObject(api.call(r)).getString("default_branch") }
    val head = JSONObject(api.call("$r/git/ref/heads/$branch")).getJSONObject("object").getString("sha")
    val base = JSONObject(api.call("$r/git/commits/$head")).getJSONObject("tree").getString("sha")
    val old = JSONObject(api.call("$r/git/trees/$base?recursive=1"))
    check(!sync || !old.getBoolean("truncated")) { "Repo terlalu besar untuk Delete & Extract" }
    val remote = old.getJSONArray("tree").let { a -> List(a.length()) { a.getJSONObject(it) } }.filter { it.getString("type") == "blob" }
    val shas = remote.associate { it.getString("path") to it.getString("sha") }
    val tree = JSONArray()
    var big = 0
    files.forEachIndexed { i, f ->
        progress("${i + 1}/${files.size}: ${f.path}")
        val data = withContext(Dispatchers.IO) { f.read() }
        val path = dir + f.path
        if (data.size > MAX) { big++; return@forEachIndexed }
        if (shas[path] == blobSha(data)) return@forEachIndexed
        val blob = JSONObject().put("content", Base64.encodeToString(data, Base64.NO_WRAP)).put("encoding", "base64")
        val sha = retry { JSONObject(api.call("$r/git/blobs", "POST", blob)).getString("sha") }
        val mode = remote.firstOrNull { it.getString("path") == path }?.getString("mode") ?: "100644"
        tree.put(JSONObject().put("path", path).put("mode", mode).put("type", "blob").put("sha", sha))
    }
    val changed = tree.length()
    if (sync) {
        // file yang ada di ZIP (termasuk yang dilewati) tidak dihapus
        val keep = all.map { dir + it.path }.toSet()
        remote.filter { it.getString("path").startsWith(dir) && it.getString("path") !in keep }.forEach {
            tree.put(JSONObject().put("path", it.getString("path")).put("mode", it.getString("mode")).put("type", "blob").put("sha", JSONObject.NULL))
        }
    }
    val skipped = all.size - changed
    if (tree.length() == 0) return "Tidak ada perubahan ($skipped file dilewati)"
    val newTree = retry { JSONObject(api.call("$r/git/trees", "POST", JSONObject().put("base_tree", base).put("tree", tree))).getString("sha") }
    val body = JSONObject().put("message", title.ifBlank { "Upload $changed file via MasterCode" }).put("tree", newTree).put("parents", JSONArray().put(head))
    val sha = retry { JSONObject(api.call("$r/git/commits", "POST", body)).getString("sha") }
    api.call("$r/git/refs/heads/$branch", "PATCH", JSONObject().put("sha", sha))
    return "$changed file ter-upload, ${tree.length() - changed} dihapus, $skipped dilewati" + if (big > 0) " ($big lebih dari 40 MB)" else ""
}

suspend fun uploadAsset(ctx: Context, token: String, url: String, uri: Uri) = withContext(Dispatchers.IO) {
    val c = java.net.URL(url.substringBefore('{') + "?name=" + Uri.encode(nameOf(ctx, uri))).openConnection() as java.net.HttpURLConnection
    c.requestMethod = "POST"; c.doOutput = true
    c.setRequestProperty("Authorization", "Bearer $token")
    c.setRequestProperty("Content-Type", "application/octet-stream")
    c.setChunkedStreamingMode(65536)
    ctx.contentResolver.openInputStream(uri)!!.use { i -> c.outputStream.use { i.copyTo(it) } }
    check(c.responseCode < 300) { "Upload asset gagal: ${c.responseCode}" }
}

private class Prompt(val text: String, val options: List<String>, val input: String?) { val result = CompletableDeferred<String?>() }

// Proses upload disimpan di luar UI, jadi tetap jalan walau sidebar ditutup
object Uploads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var msg by mutableStateOf("")
    var job by mutableStateOf<Job?>(null)
        private set
    var version by mutableIntStateOf(0)
        private set
    var includeAll by mutableStateOf(false)
    private var prompt by mutableStateOf<Prompt?>(null)

    private suspend fun show(p: Prompt): String? { prompt = p; try { return p.result.await() } finally { prompt = null } }
    private suspend fun yes(q: String) = show(Prompt(q, listOf("Ya", "Tidak"), null)) == "Ya"

    fun cancel() { job?.cancel(); prompt = null }

    private fun start(s: GitState, dir: String, sync: Boolean, zip: Boolean, api: Api, collect: suspend () -> List<Up>) {
        if (job != null) { msg = "Masih ada upload berjalan"; return }
        // salin tujuan, supaya ganti branch/repo di tengah jalan tidak nyasar
        val to = GitState().also { it.repo = s.repo; it.branch = s.branch; it.path = dir }
        job = scope.launch {
            try {
                if (sync && !yes("Hapus SEMUA file di ${dir.ifEmpty { "root repo" }} yang tidak ada di ZIP?")) { msg = "Dibatalkan"; return@launch }
                msg = "Membaca file..."
                val files = withContext(Dispatchers.IO) { collect() }
                check(files.isNotEmpty()) { "Tidak ada file" }
                val mode = if (zip) show(Prompt("Cara extract ${files.size} file:", listOf("Extract Langsung", "Extract Slow", "Batal"), null)) else "Extract Langsung"
                msg = when (mode) {
                    "Extract Langsung" -> {
                        val title = show(Prompt("Judul commit (${files.size} file ke ${to.branch})", listOf("Commit", "Batal"), if (sync) "Delete & extract via MasterCode" else "Upload via MasterCode"))
                        if (title == null) "Dibatalkan" else commit(api, to, files, title, sync, includeAll, ::yes) { msg = it }
                    }
                    "Extract Slow" -> slow(api, to, files, sync, includeAll, ::yes) { msg = it }
                    else -> "Dibatalkan"
                }
            } catch (e: CancellationException) { msg = "Dibatalkan. Commit yang sudah masuk tetap ada."; throw e }
            catch (e: Exception) { msg = e.message ?: "Upload gagal" }
            finally { job = null; version++ }
        }
    }

    internal fun files(api: Api, s: GitState, collect: () -> List<Up>) = start(s, s.path, false, false, api) { collect() }
    internal fun zip(api: Api, s: GitState, sync: Boolean, collect: () -> List<Up>) = start(s, s.path, sync, true, api) { collect() }
    fun here(ctx: Context, api: Api, s: GitState, path: String, sha: String) =
        start(s, path.substringBeforeLast('/', ""), false, true, api) {
            val raw = JSONObject(api.call("/repos/${s.repo}/git/blobs/$sha")).getString("content")
            val tmp = java.io.File(ctx.cacheDir, "extract.zip")
            tmp.writeBytes(Base64.decode(raw, 0))
            unzip(ctx, Uri.fromFile(tmp))
        }

    @Composable
    fun Dialogs() {
        val p = prompt ?: return
        var value by remember(p) { mutableStateOf(p.input ?: "") }
        AlertDialog({ p.result.complete(null) }, {}, text = {
            Column {
                Text(p.text)
                if (p.input != null) McInput(value, { value = it }, Modifier.fillMaxWidth(), singleLine = true)
                p.options.forEach { o ->
                    McButton({ p.result.complete(if (p.input == null) o else if (o == "Batal") null else value) }, Modifier.fillMaxWidth(),
                        ghost = o == "Batal" || o == "Tidak", enabled = p.input == null || o == "Batal" || value.isNotBlank()) { Text(o) }
                }
            }
        })
    }
}

// ZIP dibagi 10 bagian dulu, lalu tiap bagian dicek bedanya. Bagian tanpa perubahan tidak di-commit.
private suspend fun slow(api: Api, s: GitState, all: List<Up>, sync: Boolean, includeAll: Boolean,
                         ask: suspend (String) -> Boolean, progress: (String) -> Unit): String {
    var files = if (includeAll) all else all.filter { f -> f.path.split('/').none { it in IGNORED } }
    val secrets = files.filter { val n = it.path.substringAfterLast('/'); n == ".env" || n.startsWith(".env.") }
    if (secrets.isNotEmpty() && !ask("File rahasia terdeteksi: ${secrets.joinToString { it.path }}. Tetap upload?")) files = files - secrets.toSet()
    check(files.isNotEmpty()) { "Tidak ada file yang bisa di-upload" }
    val r = "/repos/${s.repo}"
    val dir = if (s.path.isEmpty()) "" else "${s.path}/"
    suspend fun head() = JSONObject(api.call("$r/git/ref/heads/${s.branch}")).getJSONObject("object").getString("sha")
    suspend fun treeOf(commit: String) = JSONObject(api.call("$r/git/commits/$commit")).getJSONObject("tree").getString("sha")
    progress("Membandingkan dengan repo...")
    val old = JSONObject(api.call("$r/git/trees/${treeOf(head())}?recursive=1"))
    check(!sync || !old.getBoolean("truncated")) { "Repo terlalu besar untuk Delete & Extract" }
    val remote = old.getJSONArray("tree").let { a -> List(a.length()) { a.getJSONObject(it) } }
        .filter { it.getString("type") == "blob" }.associateBy { it.getString("path") }
    val keep = all.map { dir + it.path }.toSet()
    val dead = if (sync) remote.keys.filter { it.startsWith(dir) && it !in keep } else emptyList()

    val parts = minOf(10, files.size)
    var commits = 0; var made = 0; var changed = 0; var gone = 0; var big = 0
    for (i in 0 until parts) {
        val label = "Bagian ${i + 1}/$parts"
        progress("$label: cek perubahan...")
        var add = 0; var edit = 0
        val todo = mutableListOf<Pair<String, ByteArray>>()
        for (f in files.subList(files.size * i / parts, files.size * (i + 1) / parts)) {
            val path = dir + f.path
            val data = withContext(Dispatchers.IO) { f.read() }
            val sha = remote[path]?.getString("sha")
            if (data.size > MAX) { big++; continue }
            if (sha == blobSha(data)) continue
            if (sha == null) add++ else edit++
            todo += path to data
        }
        val del = dead.subList(dead.size * i / parts, dead.size * (i + 1) / parts)
        if (todo.isEmpty() && del.isEmpty()) continue
        progress("$label: upload ${todo.size} file...")
        // upload paralel (maksimal 4) supaya cepat
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val entries = coroutineScope {
            todo.map { (path, data) -> async {
                gate.withPermit {
                    val blob = JSONObject().put("content", Base64.encodeToString(data, Base64.NO_WRAP)).put("encoding", "base64")
                    val sha = retry { JSONObject(api.call("$r/git/blobs", "POST", blob)).getString("sha") }
                    JSONObject().put("path", path).put("mode", remote[path]?.getString("mode") ?: "100644").put("type", "blob").put("sha", sha)
                }
            } }.awaitAll()
        }
        val tree = JSONArray(entries)
        del.forEach { tree.put(JSONObject().put("path", it).put("mode", remote.getValue(it).getString("mode")).put("type", "blob").put("sha", JSONObject.NULL)) }
        val what = listOf("Create" to add, "Update" to edit, "Delete" to del.size).filter { it.second > 0 }
        val single = todo.map { it.first }.plus(del).singleOrNull()
        val title = if (single != null) "${what[0].first} $single" else what.joinToString(", ") { "${it.first} ${it.second}" } + " file (${i + 1}/$parts)"
        progress("$label: $title")
        val parent = head()
        val base = treeOf(parent)
        val newTree = retry { JSONObject(api.call("$r/git/trees", "POST", JSONObject().put("base_tree", base).put("tree", tree))).getString("sha") }
        val body = JSONObject().put("message", title).put("tree", newTree).put("parents", JSONArray().put(parent))
        val sha = retry { JSONObject(api.call("$r/git/commits", "POST", body)).getString("sha") }
        api.call("$r/git/refs/heads/${s.branch}", "PATCH", JSONObject().put("sha", sha))
        commits++; made += add; changed += edit; gone += del.size
    }
    if (commits == 0) return "Tidak ada perubahan, tidak ada commit"
    return "Selesai $commits commit: $made dibuat, $changed diubah, $gone dihapus" + if (big > 0) " ($big lebih dari 40 MB)" else ""
}

@Composable
fun UploadBar(api: Api, s: GitState) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val pick: (List<Uri>) -> Unit = { list -> if (list.isNotEmpty()) Uploads.files(api, s) { list.map { u -> Up(nameOf(ctx, u)) { bytes(ctx, u) } } } }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents(), pick)
    var keepName by remember { mutableStateOf(true) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { t ->
        if (t != null) Uploads.files(api, s) {
            val id = D.getTreeDocumentId(t)
            val prefix = if (keepName) nameOf(ctx, D.buildDocumentUriUsingTree(t, id)) + "/" else ""
            mutableListOf<Up>().also { walk(ctx, t, id, prefix, it) }
        }
    }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) Uploads.zip(api, s, false) { unzip(ctx, u) } }
    val syncZip = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) Uploads.zip(api, s, true) { unzip(ctx, u) } }
    Box {
        McButton({ open = true }, enabled = Uploads.job == null) { Text("Upload") }
        DropdownMenu(open, { open = false }) {
            listOf<Pair<String, () -> Unit>>(
                "Upload File" to { many.launch("*/*") },
                "Upload Gambar" to { many.launch("image/*") },
                "Upload Folder" to { keepName = true; folder.launch(null) },
                "Upload Isi Folder" to { keepName = false; folder.launch(null) },
                "Extract Zip" to { zip.launch("*/*") },
                "Delete & Extract Zip" to { syncZip.launch("*/*") },
            ).forEach { (label, action) -> DropdownMenuItem({ Text(label) }, { open = false; action() }) }
            DropdownMenuItem({ Text((if (Uploads.includeAll) "☑" else "☐") + " Upload semua file") }, { Uploads.includeAll = !Uploads.includeAll })
        }
    }
}
