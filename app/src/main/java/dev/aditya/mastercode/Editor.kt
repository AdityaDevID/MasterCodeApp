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
fun Editor(api: Api, s: GitState, work: java.io.File, back: () -> Unit) {
    val scope = rememberCoroutineScope()
    val doc = s.docs.firstOrNull { it.key == s.key(s.file ?: "") } ?: return
    var side by remember { mutableStateOf(false) }
    var term by remember { mutableStateOf(false) }
    var commit by remember { mutableStateOf(false) }
    var close by remember { mutableStateOf<Doc?>(null) }
    var delete by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tree by remember { mutableStateOf(listOf<Pair<String, Boolean>>()) }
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
        if (d.key == doc.key) s.file = s.docs.lastOrNull { it.key == s.key(it.path) }?.path
    }
    fun body(text: String) = JSONObject().put("message", text).apply { if (s.branch.isNotEmpty()) put("branch", s.branch) }
    LaunchedEffect(s.repo, s.branch) {
        try {
            val a = JSONObject(api.call("/repos/${s.repo}/git/trees/${s.branch.ifEmpty { "HEAD" }}?recursive=1")).getJSONArray("tree")
            tree = List(a.length()) { a.getJSONObject(it).let { o -> o.getString("path") to (o.getString("type") == "tree") } }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { status = e.message ?: "Gagal" }
    }
    close?.let { d ->
        AlertDialog({ close = null }, { TextButton({ close = null; remove(d) }) { Text("Buang") } },
            dismissButton = { TextButton({ close = null }) { Text("Batal") } }, title = { Text("Buang perubahan ${d.path}?") })
    }
    if (delete) AlertDialog({ delete = false }, { TextButton({ delete = false; go {
        api.call(api.contents(s.repo, doc.path), "DELETE", body("Delete ${doc.path}").put("sha", doc.sha)); remove(doc)
    } }) { Text("Hapus") } }, dismissButton = { TextButton({ delete = false }) { Text("Batal") } }, title = { Text("Hapus ${doc.path}?") })
    if (commit) AlertDialog({ commit = false }, { Button({ commit = false; go {
        val sent = doc.text.text
        val b = body(message.ifBlank { "Update ${doc.path} via MasterCode" })
            .put("content", android.util.Base64.encodeToString(sent.toByteArray(), android.util.Base64.NO_WRAP))
        if (doc.sha.isNotEmpty()) b.put("sha", doc.sha)
        doc.sha = JSONObject(api.call(api.contents(s.repo, doc.path), "PUT", b)).getJSONObject("content").getString("sha")
        doc.original = sent; message = ""; status = "✓ Ter-commit"
    } }) { Text("Commit") } }, title = { Text("Commit changes") },
        text = { OutlinedTextField(message, { message = it }, label = { Text("Judul commit") }) })

    Column(Modifier.fillMaxSize().background(Color(0xFF1E1E1E))) {
        Row(Modifier.fillMaxWidth().background(Panel).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Action("✕", onClick = back)
            Action("☰") { side = !side }
            Text(s.repo.substringAfter('/'), color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(end = 8.dp))
            Action("⎇ Commit", !busy && (doc.sha.isEmpty() || doc.text.text != doc.original)) { commit = true }
            Action(">_ Terminal") { term = !term }
            Action("⤓ Simpan") { java.io.File(work, doc.path.substringAfterLast('/')).writeText(doc.text.text); status = "Disimpan ke workspace" }
            Action("🗑", !busy && doc.sha.isNotEmpty()) { delete = true }
        }
        HorizontalDivider(color = Line)
        Row(Modifier.fillMaxWidth().background(Panel).horizontalScroll(rememberScrollState())) {
            s.docs.filter { it.key == s.key(it.path) }.forEach { d ->
                val on = d.key == doc.key
                Row(Modifier.background(if (on) Color(0xFF1E1E1E) else Panel).clickable { s.file = d.path }) {
                    Action(d.path.substringAfterLast('/') + if (d.text.text != d.original) " ●" else "") { s.file = d.path }
                    Action("×") { if (d.text.text != d.original) close = d else remove(d) }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.weight(1f)) {
            AnimatedVisibility(side, enter = expandHorizontally(), exit = shrinkHorizontally()) {
                LazyColumn(Modifier.width(210.dp).fillMaxHeight().background(Base)) {
                    item { Text("EXPLORER", Modifier.padding(10.dp), color = Muted, fontSize = 11.sp) }
                    val visible = tree.filter { (p, _) -> p.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }.all { it in opened } }
                    items(visible) { (p, dir) ->
                        Text((if (!dir) "  " else if (p in opened) "⌄ " else "› ") + p.substringAfterLast('/'),
                            Modifier.fillMaxWidth().background(if (p == doc.path) Color(0xFF37373D) else Color.Transparent)
                                .clickable { if (dir) opened = if (p in opened) opened - p else opened + p else go { s.load(api, p); side = false } }
                                .padding(start = (8 + 12 * p.count { it == '/' }).dp, top = 7.dp, bottom = 7.dp),
                            color = Color(0xFFCCCCCC), fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
            val code = mono.copy(color = Color(0xFFD4D4D4), lineHeight = 19.sp)
            key(doc.key) {
                Row(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    Text((1..doc.text.text.count { it == '\n' } + 1).joinToString("\n"), Modifier.padding(horizontal = 8.dp),
                        style = code.copy(color = Color(0xFF858585), textAlign = androidx.compose.ui.text.style.TextAlign.End))
                    Box(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                        BasicTextField(doc.text, { doc.text = it }, Modifier.widthIn(min = 1000.dp), textStyle = code,
                            cursorBrush = SolidColor(Color.White), visualTransformation = highlight)
                    }
                }
            }
        }
        AnimatedVisibility(term) { Box(Modifier.height(260.dp)) { Terminal(api.token, s.repo) } }
        val before = doc.text.text.take(doc.text.selection.start)
        Row(Modifier.fillMaxWidth().background(Color(0xFF007ACC)).padding(horizontal = 10.dp, vertical = 3.dp)) {
            Text(status.ifEmpty { "⎇ ${s.branch.ifEmpty { "default" }}" }, Modifier.weight(1f), color = Color.White, fontSize = 11.sp, maxLines = 1)
            Text("Ln ${before.count { it == '\n' } + 1}, Col ${before.length - before.lastIndexOf('\n')}  UTF-8  ${doc.path.substringAfterLast('.')}", color = Color.White, fontSize = 11.sp)
        }
    }
}
