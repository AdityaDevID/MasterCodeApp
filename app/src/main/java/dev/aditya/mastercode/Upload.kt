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
import org.json.JSONArray
import org.json.JSONObject
import java.util.zip.ZipInputStream

private class Up(val path: String, val read: () -> ByteArray)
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
    catch (e: ApiError) { if (e.code != 429 && e.code < 500) throw e; delay(i * 3000L) }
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

@Composable
fun UploadBar(api: Api, s: GitState, done: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(false) }
    var includeAll by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var question by remember { mutableStateOf<Pair<String, CompletableDeferred<Boolean>>?>(null) }
    val ask: suspend (String) -> Boolean = { q -> CompletableDeferred<Boolean>().also { question = q to it }.await() }
    fun answer(v: Boolean) { question?.second?.complete(v); question = null }
    fun go(sync: Boolean = false, collect: () -> List<Up>) {
        job = scope.launch {
            msg = "Membaca file..."
            try {
                if (sync && !ask("Hapus SEMUA file di ${s.path.ifEmpty { "root repo" }} yang tidak ada di ZIP?")) { msg = "Dibatalkan"; return@launch }
                val files = withContext(Dispatchers.IO) { collect() }
                check(files.isNotEmpty()) { "Tidak ada file" }
                if (!ask("Commit ${files.size} file ke ${s.branch}?")) { msg = "Dibatalkan"; return@launch }
                msg = commit(api, s, files, title, sync, includeAll, ask) { msg = it }
                done()
            } catch (e: CancellationException) { msg = "Dibatalkan"; throw e } catch (e: Exception) { msg = e.message ?: "Upload gagal" }
            finally { job = null }
        }
    }
    val pick: (List<Uri>) -> Unit = { list -> if (list.isNotEmpty()) go { list.map { u -> Up(nameOf(ctx, u)) { bytes(ctx, u) } } } }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents(), pick)
    var keepName by remember { mutableStateOf(true) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { t ->
        if (t != null) go {
            val id = D.getTreeDocumentId(t)
            val prefix = if (keepName) nameOf(ctx, D.buildDocumentUriUsingTree(t, id)) + "/" else ""
            mutableListOf<Up>().also { walk(ctx, t, id, prefix, it) }
        }
    }
    val zip = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) go { unzip(ctx, u) } }
    val syncZip = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u -> if (u != null) go(true) { unzip(ctx, u) } }

    question?.let { (q, _) ->
        AlertDialog({ answer(false) }, { TextButton({ answer(true) }) { Text("Ya") } },
            dismissButton = { TextButton({ answer(false) }) { Text("Tidak") } }, text = { Text(q) })
    }
    Row {
        Box {
            McButton({ open = true }, enabled = job == null) { Text("Upload") }
            DropdownMenu(open, { open = false }) {
                listOf<Pair<String, () -> Unit>>(
                    "Upload File" to { many.launch("*/*") },
                    "Upload Gambar" to { many.launch("image/*") },
                    "Upload Folder" to { keepName = true; folder.launch(null) },
                    "Upload Isi Folder" to { keepName = false; folder.launch(null) },
                    "Extract Zip" to { zip.launch("*/*") },
                    "Delete & Extract Zip" to { syncZip.launch("*/*") },
                ).forEach { (label, action) -> DropdownMenuItem({ Text(label) }, { open = false; action() }) }
                DropdownMenuItem({ Text((if (includeAll) "☑" else "☐") + " Upload semua file") }, { includeAll = !includeAll })
            }
        }
        if (job != null) TextButton({ answer(false); job?.cancel() }) { Text("Batalkan") }
    }
        if (msg.isNotEmpty()) Text(msg, maxLines = 3)
}

suspend fun extractHere(ctx: Context, api: Api, s: GitState, path: String, sha: String): String {
    val tmp = java.io.File(ctx.cacheDir, "extract.zip")
    tmp.writeBytes(android.util.Base64.decode(org.json.JSONObject(api.call("/repos/${s.repo}/git/blobs/$sha")).getString("content"), 0))
    val old = s.path
    s.path = path.substringBeforeLast('/', "")
    try {
        val files = withContext(Dispatchers.IO) { unzip(ctx, Uri.fromFile(tmp)) }
        return commit(api, s, files, "Extract $path", false, false, { true }) {}
    } finally { s.path = old; tmp.delete() }
}
