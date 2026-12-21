package dev.aditya.mastercode

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONObject

class Doc(val key: String, val path: String, var sha: String, original: String) {
    var original by mutableStateOf(original)
    var text by mutableStateOf(TextFieldValue(original))
}

fun GitState.key(path: String) = "$repo:$branch:$path"

suspend fun GitState.load(api: Api, path: String) {
    if (docs.none { it.key == key(path) }) {
        val f = JSONObject(api.call(api.contents(repo, path) + if (branch.isEmpty()) "" else "?ref=$branch"))
        check(f.optString("encoding") == "base64") { "File terlalu besar (>1 MB)" }
        val bytes = android.util.Base64.decode(f.getString("content"), 0)
        val text = String(bytes)
        check(0.toByte() !in bytes && text.toByteArray().contentEquals(bytes)) { "File biner tidak bisa diedit" }
        docs.add(Doc(key(path), path, f.getString("sha"), text))
    }
    file = path
}

private val rules = listOf(
    Regex("\\b\\d+(\\.\\d+)?\\b") to Color(0xFFB5CEA8),
    Regex("\\b(fun|val|var|class|object|import|package|return|if|else|for|while|when|const|let|function|export|default|from|async|await|def|public|private|new|try|catch|true|false|null|this|interface|type|struct|fn|use)\\b") to Color(0xFF569CD6),
    Regex("</?[A-Za-z][\\w.-]*") to Color(0xFF4EC9B0),
    Regex("\"(\\\\.|[^\"\\\\\n])*\"|'(\\\\.|[^'\\\\\n])*'|`[^`]*`") to Color(0xFFCE9178),
    Regex("(?m)(//.*|^\\s*#.*)$|/\\*[\\s\\S]*?\\*/|<!--[\\s\\S]*?-->") to Color(0xFF6A9955),
)

private val highlight = VisualTransformation { src ->
    val b = AnnotatedString.Builder(src.text)
    if (src.length < 30000) rules.forEach { (r, c) -> r.findAll(src.text).forEach { b.addStyle(SpanStyle(color = c), it.range.first, it.range.last + 1) } }
    TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
}

@Composable
private fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) =
    Text(label, Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        color = if (enabled) Color(0xFFE6EDF3) else Muted, fontSize = 13.sp)

@Composable
fun Editor(api: Api, s: GitState, work: java.io.File, exit: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val doc = s.docs.firstOrNull { it.key == s.key(s.file ?: "") }
    val mine = s.docs.filter { it.key == s.key(it.path) }
    val dirty = mine.filter { it.text.text != it.original }
    var side by remember { mutableStateOf(s.file == null) }
    var term by remember { mutableStateOf(false) }
    var commit by remember { mutableStateOf(false) }
    var close by remember { mutableStateOf<Doc?>(null) }
    var delete by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var fresh by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var tree by remember(s.repo, s.branch) { mutableStateOf(listOf<Pair<String, Boolean>>()) }
    var opened by remember { mutableStateOf(setOf<String>()) }
    fun go(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; status = ""
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { status = e.message ?: "Gagal" }
            busy = false
        }
    }
    fun remove(d: Doc) {
        s.docs.remove(d)
        if (d.path == s.file) s.file = s.docs.lastOrNull { it.key == s.key(it.path) }?.path
    }
    fun body(text: String) = JSONObject().put("message", text).apply { if (s.branch.isNotEmpty()) put("branch", s.branch) }
    LaunchedEffect(s.repo, s.branch, reload) {
        try {
            val a = JSONObject(api.call("/repos/${s.repo}/git/trees/${s.branch.ifEmpty { "HEAD" }}?recursive=1")).getJSONArray("tree")
            tree = List(a.length()) { a.getJSONObject(it).let { o -> o.getString("path") to (o.getString("type") == "tree") } }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { status = e.message ?: "Gagal" }
    }
    androidx.activity.compose.BackHandler { if (side && doc != null) side = false else if (term) term = false else exit() }
    close?.let { d ->
        AlertDialog({ close = null }, { TextButton({ close = null; remove(d) }) { Text("Buang") } },
            dismissButton = { TextButton({ close = null }) { Text("Batal") } }, title = { Text("Buang perubahan ${d.path}?") })
    }
    if (delete && doc != null) AlertDialog({ delete = false }, { TextButton({ delete = false; go {
        api.call(api.contents(s.repo, doc.path), "DELETE", body("Delete ${doc.path}").put("sha", doc.sha)); remove(doc); reload++
    } }) { Text("Hapus") } }, dismissButton = { TextButton({ delete = false }) { Text("Batal") } }, title = { Text("Hapus ${doc.path}?") })
    if (commit) AlertDialog({ commit = false }, { Button({ commit = false; go {
        dirty.forEach { d ->
            val sent = d.text.text
            val b = body(message.ifBlank { "Update ${d.path} via MasterCode" })
                .put("content", android.util.Base64.encodeToString(sent.toByteArray(), android.util.Base64.NO_WRAP))
            if (d.sha.isNotEmpty()) b.put("sha", d.sha)
            d.sha = JSONObject(api.call(api.contents(s.repo, d.path), "PUT", b)).getJSONObject("content").getString("sha")
            d.original = sent
        }
        message = ""; status = "✓ Ter-commit"; reload++
    } }) { Text("Commit") } }, title = { Text("Commit ${dirty.size} file") }, text = {
        Column {
            dirty.forEach { Text("● ${it.path}", color = Color(0xFFE3B341), fontSize = 12.sp) }
            OutlinedTextField(message, { message = it }, label = { Text("Judul commit") })
        }
    })

    Column(Modifier.fillMaxSize().background(Base)) {
        Row(Modifier.fillMaxWidth().background(Panel).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Action(if (side) "✕" else "☰") { side = !side }
            Text(s.repo.substringAfter('/'), Modifier.weight(1f), color = Color.White, fontSize = 14.sp, maxLines = 1)
            Row(Modifier.weight(2f, fill = false).horizontalScroll(rememberScrollState())) {
                if (dirty.isNotEmpty()) Action("⎇ ${dirty.size} Perubahan", !busy) { commit = true }
                Action("⚗ Test") { s.tab = "Actions"; side = true }
                Action(">_ Terminal") { term = !term }
                Action("⤓ ZIP") { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/${s.repo}/archive/${s.branch.ifEmpty { "HEAD" }}.zip"))) }
                Action("⧉ Copy", !busy) { go { api.call("/repos/${s.repo}/forks", "POST"); status = "Repo disalin ke akunmu" } }
                Action("★") { go { api.call("/user/starred/${s.repo}", "PUT"); status = "Diberi bintang" } }
                Action("⑂ ${s.branch.ifEmpty { "default" }}") { s.tab = "Branch"; side = true }
            }
        }
        HorizontalDivider(color = Line)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            Column(Modifier.fillMaxSize().background(Color(0xFF1E1E1E))) {
                Row(Modifier.fillMaxWidth().background(Panel).horizontalScroll(rememberScrollState())) {
                    mine.forEach { d ->
                        Row(Modifier.background(if (d.path == s.file) Color(0xFF1E1E1E) else Panel)) {
                            Action(d.path.substringAfterLast('/') + if (d.text.text != d.original) " ●" else "") { s.file = d.path }
                            Action("×") { if (d.text.text != d.original) close = d else remove(d) }
                        }
                    }
                }
                if (doc == null) Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("Pilih file dari sidebar untuk mulai edit, atau buat file baru.", color = Muted)
                } else {
                    Row {
                        Action("⤓ Simpan lokal") { java.io.File(work, doc.path.substringAfterLast('/')).writeText(doc.text.text); status = "Disimpan ke workspace" }
                        Action("🗑 Hapus", !busy && doc.sha.isNotEmpty()) { delete = true }
                    }
                    val code = mono.copy(color = Color(0xFFD4D4D4), lineHeight = 19.sp)
                    key(doc.key) {
                        Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            Text((1..doc.text.text.count { it == '\n' } + 1).joinToString("\n"), Modifier.padding(horizontal = 8.dp),
                                style = code.copy(color = Color(0xFF858585), textAlign = androidx.compose.ui.text.style.TextAlign.End))
                            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                                BasicTextField(doc.text, { doc.text = it }, Modifier.widthIn(min = 1000.dp), textStyle = code,
                                    cursorBrush = SolidColor(Color.White), visualTransformation = highlight)
                            }
                        }
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(side, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
                Column(Modifier.width(300.dp).fillMaxHeight().background(Panel).border(1.dp, Line)) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("File" to "Files", "Commits" to "Logs", "Issues" to "Issues", "PR" to "PR", "Releases" to "Release", "Setting" to "Setting",
                            "Branch" to "Branch", "Actions" to "Actions", "README" to "README", "Secrets" to "Secrets", "Kolab" to "Kolab").forEach { (id, label) ->
                            Action(label, s.tab != id) { s.tab = id }
                        }
                    }
                    HorizontalDivider(color = Line)
                    when (s.tab) {
                        "File" -> LazyColumn(Modifier.padding(horizontal = 8.dp)) {
                            item {
                                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Cari file...") }, singleLine = true)
                                UploadBar(api, s) { reload++ }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(fresh, { fresh = it }, Modifier.weight(1f), placeholder = { Text("File baru di /${s.path}") }, singleLine = true)
                                    Action("+ Buat", fresh.isNotBlank()) {
                                        val p = if (s.path.isEmpty()) fresh.trim() else "${s.path}/${fresh.trim()}"
                                        if (tree.none { it.first == p } && s.docs.none { it.key == s.key(p) }) {
                                            s.docs.add(Doc(s.key(p), p, "", "")); s.file = p; side = false; fresh = ""
                                        } else status = "File sudah ada"
                                    }
                                }
                                if (s.path.isNotEmpty()) Action("Folder tujuan: /${s.path}  ✕") { s.path = "" }
                            }
                            val visible = if (search.isNotBlank()) tree.filter { !it.second && it.first.contains(search, true) }
                                else tree.filter { (p, _) -> p.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }.all { it in opened } }
                            items(visible) { (p, dir) ->
                                Text((if (!dir) "📄 " else if (p in opened) "⌄ 📂 " else "› 📁 ") + if (search.isBlank()) p.substringAfterLast('/') else p,
                                    Modifier.fillMaxWidth().background(if (p == s.file) Color(0xFF1F3A63) else Color.Transparent)
                                        .clickable {
                                            if (dir) { opened = if (p in opened) opened - p else opened + p; s.path = if (p in opened) p else "" }
                                            else go { s.load(api, p); side = false }
                                        }
                                        .padding(start = if (search.isBlank()) (4 + 14 * p.count { it == '/' }).dp else 4.dp, top = 8.dp, bottom = 8.dp),
                                    color = Color(0xFFE6EDF3), fontSize = 13.sp, maxLines = 1)
                            }
                        }
                        "README", "Secrets", "Setting" -> key(s.tab) { Column(Modifier.padding(8.dp)) { Extra(api, s) } }
                        else -> key(s.tab) { Column(Modifier.padding(8.dp)) { RepoTab(api, s) } }
                    }
                }
            }
        }
        AnimatedVisibility(term) { Box(Modifier.height(260.dp)) { Terminal(api.token, s.repo) } }
        val before = doc?.text?.let { it.text.take(it.selection.start) } ?: ""
        Row(Modifier.fillMaxWidth().background(Color(0xFF007ACC)).padding(horizontal = 10.dp, vertical = 3.dp)) {
            Text(status.ifEmpty { "⎇ ${s.branch.ifEmpty { "default" }}" }, Modifier.weight(1f), color = Color.White, fontSize = 11.sp, maxLines = 1)
            if (doc != null) Text("Ln ${before.count { it == '\n' } + 1}, Col ${before.length - before.lastIndexOf('\n')}  UTF-8  ${doc.path.substringAfterLast('.')}", color = Color.White, fontSize = 11.sp)
        }
    }
}
