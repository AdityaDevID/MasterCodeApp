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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import org.json.JSONObject

class Doc(val key: String, val path: String, var sha: String, original: String) {
    var original by mutableStateOf(original)
    var text by mutableStateOf(TextFieldValue(original))
    var editing by mutableStateOf(false)
    var bytes by mutableStateOf(ByteArray(0))
    var binary = false
    val dirty get() = text.text != this.original
}

fun GitState.key(path: String) = "$repo:$branch:$path"

suspend fun GitState.load(api: Api, path: String) {
    if (docs.none { it.key == key(path) }) {
        val f = JSONObject(api.call(api.contents(repo, path) + if (branch.isEmpty()) "" else "?ref=$branch"))
        val sha = f.getString("sha")
        val raw = if (f.optString("encoding") == "base64") f.getString("content") else JSONObject(api.call("/repos/$repo/git/blobs/$sha")).getString("content")
        val bytes = android.util.Base64.decode(raw, 0)
        val text = String(bytes)
        val bin = 0.toByte() in bytes || !text.toByteArray().contentEquals(bytes)
        docs.add(Doc(key(path), path, sha, if (bin) "" else text).also { it.binary = bin; it.bytes = bytes })
    }
    file = path
}

private val rules = listOf(
    Regex("\\b\\d+(\\.\\d+)?\\b") to Color(0xFFA5D6FF),
    Regex("\\b(fun|val|var|class|object|import|package|return|if|else|for|while|when|const|let|function|export|default|from|async|await|def|public|private|new|try|catch|true|false|null|this|interface|type|struct|fn|use)\\b") to Color(0xFFFF7B72),
    Regex("</?[A-Za-z][\\w.-]*") to Color(0xFFD2A8FF),
    Regex("\"(\\\\.|[^\"\\\\\n])*\"|'(\\\\.|[^'\\\\\n])*'|`[^`]*`") to Color(0xFFA5D6FF),
    Regex("(?m)(//.*|^\\s*#.*)$|/\\*[\\s\\S]*?\\*/|<!--[\\s\\S]*?-->") to Color(0xFF8B949E),
)

private val highlight = VisualTransformation { src ->
    val b = AnnotatedString.Builder(src.text)
    if (src.length < 30000) rules.forEach { (r, c) -> r.findAll(src.text).forEach { b.addStyle(SpanStyle(color = c), it.range.first, it.range.last + 1) } }
    TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
}

private class Node(val path: String, val dir: Boolean, val sha: String, val mode: String)
private class Ask(val title: String, val value: String?, val ok: String, val run: (String) -> Unit)
private val Gray = Color(0xFFD1D5DB); private val Red = Color(0xFFF87171); private val Yellow = Color(0xFFEAB308)
private fun ext(p: String) = p.substringAfterLast('.').lowercase()

@Composable
private fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(onClick = close).padding(16.dp), contentAlignment = Alignment.BottomCenter) {
            val shape = RoundedCornerShape(12.dp)
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).clip(shape).background(Panel).border(1.dp, Line, shape).clickable {}.padding(8.dp)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(title, Modifier.weight(1f), color = Muted, fontSize = 14.sp)
                    Box(Modifier.clickable(onClick = close)) { Ic(Fa.Xmark, Muted, 14.dp) }
                }
                content()
            }
        }
    }

@Composable
private fun Entry(icon: Triple<Float, Float, String>, label: String, tint: Color = Accent, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Ic(icon, tint, 14.dp); Text(label, color = if (tint == Red) Red else Color.White, fontSize = 14.sp)
    }

@Composable
private fun Btn(icon: Triple<Float, Float, String>?, label: String = "", tint: Color = Gray, fill: Color = Color.Transparent, border: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.padding(horizontal = 3.dp).clip(shape).background(fill).then(if (border) Modifier.border(1.dp, Line, shape) else Modifier)
        .clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (icon != null) Ic(icon, tint, 12.dp)
        if (label.isNotEmpty()) Text(label, color = tint, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
fun Editor(api: Api, s: GitState, exit: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val prefs = remember { ctx.getSharedPreferences("mc_editor", 0) }
    var size by remember { mutableIntStateOf(prefs.getInt("size", 14)) }
    var wrap by remember { mutableStateOf(prefs.getBoolean("wrap", true)) }
    val doc = s.docs.firstOrNull { it.key == s.key(s.file ?: "") }
    val mine = s.docs.filter { it.key == s.key(it.path) }
    val dirty = mine.filter { it.dirty }
    var side by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var target by remember { mutableStateOf<Node?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var canEdit by remember { mutableStateOf(false) }
    var branches by remember { mutableStateOf(listOf<String>()) }
    var tree by remember { mutableStateOf(listOf<Node>()) }
    var opened by remember { mutableStateOf<Set<String>?>(null) }
    var preview by remember(s.file) { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val r = "/repos/${s.repo}"
    fun go(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; status = ""
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { status = e.message ?: "Gagal" }
            busy = false
        }
    }
    LaunchedEffect(s.repo, s.branch, reload, Uploads.version) {
        try {
            val info = JSONObject(api.call(r))
            canEdit = info.optJSONObject("permissions")?.optBoolean("push") == true
            if (s.branch.isEmpty()) { s.branch = info.getString("default_branch"); return@LaunchedEffect }
            branches = api.list("$r/branches?per_page=100").map { it.getString("name") }
            val a = JSONObject(api.call("$r/git/trees/${s.branch}?recursive=1")).getJSONArray("tree")
            tree = List(a.length()) { a.getJSONObject(it).let { o -> Node(o.getString("path"), o.getString("type") == "tree", o.getString("sha"), o.getString("mode")) } }
            if (opened == null) opened = tree.filter { it.dir && '/' !in it.path }.map { it.path }.toSet()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { status = e.message ?: "Gagal" }
    }
    LaunchedEffect(status) { if (status.isNotEmpty()) { kotlinx.coroutines.delay(3500); status = "" } }

    // satu commit untuk banyak perubahan (Git Trees API)
    suspend fun push(message: String, entries: List<JSONObject>) {
        val head = JSONObject(api.call("$r/git/ref/heads/${s.branch}")).getJSONObject("object").getString("sha")
        val base = JSONObject(api.call("$r/git/commits/$head")).getJSONObject("tree").getString("sha")
        val t = JSONObject(api.call("$r/git/trees", "POST", JSONObject().put("base_tree", base).put("tree", JSONArray(entries)))).getString("sha")
        val c = JSONObject(api.call("$r/git/commits", "POST", JSONObject().put("message", message).put("tree", t).put("parents", JSONArray(listOf(head))))).getString("sha")
        api.call("$r/git/refs/heads/${s.branch}", "PATCH", JSONObject().put("sha", c))
        reload++
    }
    fun entry(path: String, mode: String = "100644") = JSONObject().put("path", path).put("mode", mode).put("type", "blob")
    fun under(n: Node) = tree.filter { !it.dir && (it.path == n.path || it.path.startsWith(n.path + "/")) }
    fun drop(d: Doc) {
        s.docs.remove(d)
        if (d.path == s.file) s.file = s.docs.lastOrNull { it.key == s.key(it.path) }?.path
    }
    fun blobSha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-1").digest("blob ${b.size}\u0000".toByteArray() + b).joinToString("") { "%02x".format(it) }
    fun commitDocs(list: List<Doc>) {
        ask = Ask("Pesan Commit", if (list.size == 1) "Update ${list[0].path}" else "Update ${list.size} file", "Commit & Simpan") { msg ->
            go {
                list.filter { it.sha.isNotEmpty() }.forEach {
                    val now = JSONObject(api.call(api.contents(s.repo, it.path) + "?ref=${s.branch}")).getString("sha")
                    check(now == it.sha) { "${it.path} sudah berubah di GitHub. Tutup tab lalu buka lagi." }
                }
                val sent = list.map { it to it.text.text }
                push(msg, sent.map { (d, v) -> entry(d.path, tree.firstOrNull { it.path == d.path }?.mode ?: "100644").put("content", v) })
                sent.forEach { (d, v) -> d.original = v; d.sha = blobSha(v.toByteArray()); d.editing = false }
                status = "✓ Ter-commit"
            }
        }
    }
    fun create(path: String) {
        if (tree.any { it.path == path }) { status = "File sudah ada"; return }
        s.docs.add(Doc(s.key(path), path, "", "").also { it.editing = true }); s.file = path; side = false
    }
    val replace = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        val d = doc
        if (u != null && d != null) go {
            val data = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }
            val body = JSONObject().put("message", "Update ${d.path} via MasterCode").put("branch", s.branch).put("sha", d.sha)
                .put("content", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP))
            d.sha = JSONObject(api.call(api.contents(s.repo, d.path), "PUT", body)).getJSONObject("content").getString("sha")
            d.bytes = data; reload++
        }
    }
    BackHandler { if (side) side = false else exit() }

    Column(Modifier.fillMaxSize().background(Base)) {
        Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable { side = !side }.padding(8.dp)) { Ic(if (side) Fa.Xmark else Fa.Bars, Color.White, 16.dp) }
            Text(s.repo.substringAfter('/'), Modifier.weight(1f), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (canEdit && dirty.isNotEmpty()) Btn(Fa.Commit, "${dirty.size}", Color(0xFFFDE047)) { sheet = "changes" }
            Btn(Fa.Flask, tint = Color(0xFF4ADE80)) { sheet = "test" }
            Btn(Fa.Term, tint = Accent) { sheet = "term" }
            Btn(Fa.Down) { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/${s.repo}/archive/refs/heads/${s.branch}.zip"))) }
            if (!canEdit) Btn(Fa.Copy, tint = Color.White, fill = Accent) { go { api.call("$r/forks", "POST"); status = "Repo disalin ke akunmu" } }
            Ic(Fa.Branch, Muted, 12.dp)
            Box {
                var pick by remember { mutableStateOf(false) }
                Box(Modifier.widthIn(max = 90.dp)) { Btn(null, "${s.branch} ▾") { pick = true } }
                DropdownMenu(pick, { pick = false }) {
                    branches.forEach { b -> DropdownMenuItem({ Text(b) }, { pick = false; s.file = null; opened = null; s.branch = b }) }
                }
            }
            Btn(null, "+") {
                ask = Ask("Buat Branch Baru (dari ${s.branch})", "", "Buat") { n -> go {
                    val sha = JSONObject(api.call("$r/git/ref/heads/${s.branch}")).getJSONObject("object").getString("sha")
                    api.call("$r/git/refs", "POST", JSONObject().put("ref", "refs/heads/$n").put("sha", sha)); s.file = null; s.branch = n
                } }
            }
        }
        HorizontalDivider(color = Line)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (Uploads.job != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (Uploads.msg.isNotEmpty()) Row(Modifier.fillMaxWidth().background(Panel).padding(12.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Uploads.msg, Modifier.weight(1f), color = Gray, fontSize = 11.sp, maxLines = 2)
            Btn(null, if (Uploads.job != null) "Batalkan" else "Tutup") { if (Uploads.job != null) Uploads.cancel() else Uploads.msg = "" }
        }
        Uploads.Dialogs()
        if (!canEdit && branches.isNotEmpty()) Text("Mode lihat saja — kamu bukan pemilik repo ini. Pakai tombol Copy di atas buat nyalin ke akunmu.",
            Modifier.fillMaxWidth().background(Color(0x66422006)).padding(12.dp, 8.dp), color = Color(0xFFFDE047), fontSize = 12.sp)

        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            Column(Modifier.fillMaxSize()) {
                if (doc == null) Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Pilih file dari sidebar untuk mulai edit, atau buat file baru.", color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Row(Modifier.padding(top = 16.dp)) {
                        Btn(Fa.Search, "Buka file", fill = Panel) { sheet = "find" }
                        Btn(Fa.Search, "Cari di semua file", fill = Panel) { sheet = "find" }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().height(36.dp).background(Panel), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState())) {
                            mine.forEach { d ->
                                val on = d === doc
                                Column(Modifier.width(IntrinsicSize.Max).fillMaxHeight().background(if (on) Base else Panel).clickable { s.file = d.path }) {
                                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) Accent else Color.Transparent))
                                    Row(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(d.path.substringAfterLast('/'), color = if (on) Color.White else Muted, fontSize = 12.sp, maxLines = 1)
                                        Box(Modifier.padding(start = 4.dp).size(22.dp).clickable {
                                            if (d.dirty) ask = Ask("Buang perubahan ${d.path}?", null, "Buang") { drop(d) } else drop(d)
                                        }, contentAlignment = Alignment.Center) {
                                            if (d.dirty) Box(Modifier.size(8.dp).background(Yellow, CircleShape)) else Ic(Fa.Xmark, Muted, 9.dp)
                                        }
                                    }
                                }
                                Box(Modifier.width(1.dp).fillMaxHeight().background(Line))
                            }
                        }
                        Box(Modifier.size(36.dp).clickable { sheet = "find" }, contentAlignment = Alignment.Center) { Ic(Fa.Search, Muted, 12.dp) }
                        Box(Modifier.size(36.dp).clickable { sheet = "settings" }, contentAlignment = Alignment.Center) { Ic(Fa.Gear, Muted, 12.dp) }
                    }
                    HorizontalDivider(color = Line)
                    val e = ext(doc.path)
                    val image = e in listOf("png", "jpg", "jpeg", "gif", "webp", "ico", "bmp")
                    val html = e == "html" || e == "htm"
                    Row(Modifier.fillMaxWidth().background(Panel.copy(alpha = .5f)).padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(doc.path, Modifier.weight(1f), color = Gray, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!doc.binary) {
                            Btn(Fa.History, tint = Muted, border = false) { sheet = "history" }
                            Btn(Fa.Copy, tint = Muted, border = false) { clip.setText(AnnotatedString(doc.text.text)); status = "Isi file disalin" }
                        }
                        if (html && !doc.editing) Btn(null, if (preview) "CODE" else "HTML") { preview = !preview }
                        if (!canEdit) Text("read-only", color = Muted, fontSize = 11.sp)
                        else if (doc.binary) {
                            Btn(Fa.File, "Ganti", Color.White, Accent) { replace.launch(if (image) "image/*" else "*/*") }
                            Btn(null, "⋮", border = false) { sheet = "menu" }
                        } else if (doc.editing) {
                            if (doc.dirty) Box(Modifier.size(8.dp).background(Yellow, CircleShape))
                            Btn(Fa.Xmark, tint = Muted, border = false) { doc.text = TextFieldValue(doc.original); doc.editing = false }
                            Btn(Fa.Save, "Commit", Color.White, if (doc.dirty) Accent else Accent.copy(alpha = .4f), false) { if (doc.dirty) commitDocs(listOf(doc)) }
                        } else Btn(null, "⋮", border = false) { sheet = "menu" }
                    }
                    HorizontalDivider(color = Line)
                    val code = mono.copy(color = Color(0xFFE6EDF3), fontSize = size.sp, lineHeight = (size * 1.6f).sp)
                    if (image) {
                        val bmp = remember(doc.bytes) { android.graphics.BitmapFactory.decodeByteArray(doc.bytes, 0, doc.bytes.size)?.asImageBitmap() }
                        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            if (bmp != null) androidx.compose.foundation.Image(bmp, doc.path, Modifier.fillMaxSize()) else Text("File gambar ini masih kosong.", color = Muted)
                        }
                    } else if (doc.binary) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Btn(Fa.Play, "Buka di GitHub") { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/${s.repo}/blob/${s.branch}/${doc.path}"))) }
                    } else if (html && preview) AndroidView({ android.webkit.WebView(it).apply { settings.javaScriptEnabled = true } }, Modifier.fillMaxSize(),
                        { it.loadDataWithBaseURL(null, doc.text.text, "text/html", "utf-8", null) })
                    else if (doc.editing) key(doc.key) {
                        BasicTextField(doc.text, { doc.text = it }, Modifier.fillMaxSize().background(Color(0xFF1E1E1E)).verticalScroll(rememberScrollState()).padding(16.dp),
                            textStyle = code, cursorBrush = SolidColor(Color.White))
                    } else {
                        val lines = remember(doc.text.text) { doc.text.text.split('\n') }
                        val across = rememberScrollState()
                        SelectionContainer {
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(lines.size) { i ->
                                    Row {
                                        Text("${i + 1}", Modifier.width(44.dp).padding(end = 10.dp), style = code.copy(color = Color(0xFF6E7681), textAlign = TextAlign.End))
                                        Text(highlight.filter(AnnotatedString(lines[i])).text, (if (wrap) Modifier.weight(1f) else Modifier.weight(1f).horizontalScroll(across)), style = code, softWrap = wrap)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (side) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)).clickable { side = false })
            androidx.compose.animation.AnimatedVisibility(side, enter = slideInHorizontally(tween(200)) { -it }, exit = slideOutHorizontally(tween(200)) { -it }) {
                Column(Modifier.width(288.dp).fillMaxHeight().background(Panel).border(1.dp, Line)) {
                    val tabs = listOf(Triple("File", "Files", Fa.Code), Triple("Commits", "Logs", Fa.History), Triple("Issues", "Issues", Fa.Issue),
                        Triple("PR", "PR", Fa.Pr), Triple("Releases", "Release", Fa.Tag)) + if (canEdit) listOf(Triple("Setting", "Setting", Fa.Gear)) else emptyList()
                    Row {
                        tabs.forEach { (id, label, icon) ->
                            val c = if (s.tab == id) Accent else Muted
                            Column(Modifier.weight(1f).clickable { s.tab = id }.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Ic(icon, c, 12.dp)
                                Text(label, Modifier.padding(top = 4.dp, bottom = 6.dp), color = c, fontSize = 11.sp, maxLines = 1)
                                Box(Modifier.fillMaxWidth().height(2.dp).background(if (s.tab == id) Accent else Color.Transparent))
                            }
                        }
                    }
                    HorizontalDivider(color = Line)
                    when (s.tab) {
                        "File" -> {
                            Row(Modifier.padding(8.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Base).border(1.dp, Line, RoundedCornerShape(8.dp))
                                .clickable { side = false; sheet = "find" }.padding(12.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Ic(Fa.Search, Muted, 11.dp); Text("  Cari file atau teks...", color = Muted, fontSize = 12.sp)
                            }
                            if (canEdit) {
                                Column(Modifier.padding(horizontal = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Btn(Fa.File, "+", border = false) { ask = Ask("File baru (boleh pakai folder/nama)", "", "Buat") { create(it) } }
                                        Btn(Fa.Folder, "+", border = false) { ask = Ask("Folder baru", "", "Buat") { n -> go { push("Create folder $n", listOf(entry("$n/.gitkeep").put("content", ""))) } } }
                                        Btn(Fa.Play, border = false) { ask = Ask("Nama link video", "", "Buat") { create("$it.videolink") } }
                                        Spacer(Modifier.weight(1f))
                                    }
                                    UploadBar(api, s)
                                }
                                HorizontalDivider(color = Line)
                            }
                            val open = opened ?: emptySet()
                            val kids = remember(tree) { tree.sortedWith(compareBy<Node> { !it.dir }.thenBy { it.path.lowercase() }).groupBy { it.path.substringBeforeLast('/', "") } }
                            val rows = mutableListOf<Node>()
                            fun walk(p: String) { kids[p]?.forEach { rows.add(it); if (it.dir && it.path in open) walk(it.path) } }
                            walk("")
                            if (tree.isEmpty()) Text("Memuat daftar file...", Modifier.padding(24.dp), color = Muted, fontSize = 12.sp)
                            LazyColumn(Modifier.padding(horizontal = 4.dp)) {
                                items(rows) { n ->
                                    val depth = n.path.count { it == '/' }
                                    val on = n.path == s.file
                                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (on) Accent.copy(alpha = .2f) else Color.Transparent)
                                        .clickable {
                                            if (n.dir) opened = if (n.path in open) open - n.path else open + n.path
                                            else go { s.load(api, n.path); side = false }
                                        }.padding(start = (8 + depth * 14 + if (n.dir) 0 else 14).dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (n.dir) Ic(if (n.path in open) Fa.ChevDown else Fa.Right, Gray, 9.dp)
                                        Ic(if (!n.dir) Fa.File else if (n.path in open) Fa.FolderOpen else Fa.Folder, if (n.dir) Accent else Muted, if (n.dir) 13.dp else 11.dp)
                                        Text(n.path.substringAfterLast('/'), Modifier.weight(1f).padding(vertical = 7.dp), color = if (on) Accent else Gray, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (canEdit) Text("⋮", Modifier.clickable { target = n }.padding(horizontal = 10.dp, vertical = 4.dp), color = Muted)
                                    }
                                }
                            }
                        }
                        "Setting" -> {
                            var part by remember { mutableStateOf("Setting") }
                            Column(Modifier.padding(8.dp)) {
                                Chips(listOf("Setting", "Secrets", "Kolab"), part) { part = it }
                                key(part) { if (part == "Kolab") RepoTab(api, s, part) else Extra(api, s, part) }
                            }
                        }
                        "Releases" -> Column(Modifier.padding(8.dp)) { ReleasePanel(api, s) }
                        else -> key(s.tab) { Column(Modifier.padding(8.dp)) { RepoTab(api, s) } }
                    }
                }
            }
            if (status.isNotEmpty()) Text(status, Modifier.align(Alignment.BottomCenter).padding(16.dp).background(Panel, RoundedCornerShape(8.dp))
                .border(1.dp, Line, RoundedCornerShape(8.dp)).padding(16.dp, 8.dp), color = Color.White, fontSize = 12.sp)
        }
    }

    target?.let { n ->
        Sheet(n.path, { target = null }) {
            if (!n.dir && ext(n.path) == "zip") Entry(Fa.Down, "Extract di sini", Color(0xFF34D399)) { target = null; Uploads.here(ctx, api, s, n.path, n.sha) }
            Entry(Fa.Copy, "Duplikasi") {
                target = null
                val name = n.path.substringAfterLast('/')
                val copy = n.path.dropLast(name.length) + if (!n.dir && '.' in name.drop(1)) "${name.substringBeforeLast('.')}-copy.${name.substringAfterLast('.')}" else "$name-copy"
                go { check(tree.none { it.path == copy }) { "$copy sudah ada" }; push("Duplicate ${n.path}", under(n).map { entry(copy + it.path.removePrefix(n.path), it.mode).put("sha", it.sha) }) }
            }
            Entry(Fa.Trash, "Hapus", Red) {
                target = null
                ask = Ask("Hapus ${n.path}?", null, "Hapus") { go {
                    val gone = under(n)
                    push("Delete ${n.path}", gone.map { entry(it.path, it.mode).put("sha", JSONObject.NULL) })
                    s.docs.filter { d -> gone.any { s.key(it.path) == d.key } }.forEach { drop(it) }
                } }
            }
        }
    }
    if (doc != null) when (sheet) {
        "menu" -> Sheet(doc.path, { sheet = "" }) {
            if (!doc.binary) Entry(Fa.Code, "Edit File") { sheet = ""; doc.editing = true; preview = false }
            val node = tree.firstOrNull { it.path == doc.path }
            if (node != null) {
                Entry(Fa.File, "Rename", Muted) {
                    sheet = ""
                    ask = Ask("Nama baru", doc.path.substringAfterLast('/'), "Rename") { n ->
                        val to = doc.path.substringBeforeLast('/', "").let { if (it.isEmpty() || '/' in n) n else "$it/$n" }
                        go {
                            check(tree.none { it.path == to }) { "$to sudah ada" }
                            check(!doc.dirty) { "Commit dulu perubahannya" }
                            push("Rename ${doc.path} to $to", listOf(entry(to, node.mode).put("sha", node.sha), entry(doc.path, node.mode).put("sha", JSONObject.NULL)))
                            drop(doc); s.load(api, to)
                        }
                    }
                }
                Entry(Fa.Trash, "Hapus", Red) {
                    sheet = ""
                    ask = Ask("Hapus ${doc.path}?", null, "Hapus") { go { push("Delete ${doc.path}", listOf(entry(doc.path, node.mode).put("sha", JSONObject.NULL))); drop(doc) } }
                }
            }
        }
        "history" -> Sheet("Riwayat ${doc.path}", { sheet = "" }) {
            var log by remember { mutableStateOf<List<JSONObject>?>(null) }
            LaunchedEffect(Unit) { log = runCatching { api.list("$r/commits?sha=${s.branch}&per_page=30&path=${android.net.Uri.encode(doc.path)}") }.getOrDefault(emptyList()) }
            if (log == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn {
                items(log ?: emptyList()) { c ->
                    Entry(Fa.History, c.getJSONObject("commit").getString("message").lineSequence().first()) {
                        sheet = ""
                        if (canEdit) go {
                            val old = JSONObject(api.call(api.contents(s.repo, doc.path) + "?ref=${c.getString("sha")}")).getString("content")
                            doc.text = TextFieldValue(String(android.util.Base64.decode(old, 0))); doc.editing = true
                            status = "Versi lama dimuat, Commit untuk menyimpan"
                        }
                    }
                }
            }
        }
    }
    when (sheet) {
        "find" -> Sheet("Cari file atau teks", { sheet = "" }) {
            var q by remember { mutableStateOf("") }
            var hits by remember { mutableStateOf(listOf<String>()) }
            McInput(q, { q = it; hits = emptyList() }, Modifier.fillMaxWidth(), placeholder = { Text("Ketik nama file atau teks") }, singleLine = true)
            Btn(Fa.Search, "Cari di isi file (branch utama)") { go { val a = JSONObject(api.call("/search/code?q=${android.net.Uri.encode("$q repo:${s.repo}")}")).getJSONArray("items"); hits = List(a.length()) { a.getJSONObject(it).getString("path") } } }
            LazyColumn {
                items(hits.ifEmpty { tree.filter { !it.dir && it.path.contains(q, true) }.map { it.path } }) { p ->
                    Entry(Fa.File, p, Muted) { sheet = ""; go { s.load(api, p) } }
                }
            }
        }
        "settings" -> Sheet("Pengaturan editor", { sheet = "" }) {
            fun set(v: Int) { size = v.coerceIn(10, 24); prefs.edit().putInt("size", size).apply() }
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ukuran huruf: $size", Modifier.weight(1f), color = Color.White)
                Btn(null, "  −  ") { set(size - 1) }; Btn(null, "  +  ") { set(size + 1) }
            }
            Entry(Fa.Code, "Bungkus baris: ${if (wrap) "Aktif" else "Mati"}") { wrap = !wrap; prefs.edit().putBoolean("wrap", wrap).apply() }
        }
        "changes" -> Sheet("${dirty.size} perubahan belum di-commit", { sheet = "" }) {
            dirty.forEach { d -> Entry(Fa.File, d.path, Yellow) { sheet = ""; s.file = d.path } }
            McButton({ sheet = ""; commitDocs(dirty) }, Modifier.fillMaxWidth()) { Text("Commit semua") }
        }
        "test", "term" -> Dialog({ sheet = "" }, DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Base).padding(8.dp)) {
                Row { Text(if (sheet == "test") "Test" else "Terminal", Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold); Btn(Fa.Xmark) { sheet = "" } }
                if (sheet == "test") ActionsPanel(api, s) else Terminal(api.token, s.repo, s.branch)
            }
        }
    }
    ask?.let { a ->
        var v by remember(a) { mutableStateOf(a.value ?: "") }
        Sheet(a.title, { ask = null }) {
            if (a.value != null) McInput(v, { v = it }, Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                McButton({ ask = null }, Modifier.weight(1f), ghost = true) { Text("Batal") }
                McButton({ ask = null; a.run(v.trim()) }, Modifier.weight(1f), enabled = a.value == null || v.isNotBlank()) { Text(a.ok) }
            }
        }
    }
}
