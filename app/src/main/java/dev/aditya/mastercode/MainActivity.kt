// MasterCode by AdityaDevID - github.com/AdityaDevID
package dev.aditya.mastercode

import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONObject
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight

import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFF2F81F7), onPrimary = Color.White, background = Base, surface = Base,
                surfaceVariant = Panel, surfaceContainer = Panel, outline = Line, outlineVariant = Line, secondaryContainer = Color(0xFF1F3A63))) {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) { App() }
            }
        }
    }
}

val Base = Color(0xFF0D1117); val Panel = Color(0xFF161B22); val Line = Color(0xFF30363D); val Muted = Color(0xFF8B949E)
val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)

@Composable
fun McCard(onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(Panel)
        .border(1.dp, Line, RoundedCornerShape(16.dp))
    Column((if (onClick != null) m.clickable(onClick = onClick) else m).padding(14.dp), content = content)
}

@Composable
fun Chips(all: List<String>, selected: String, pick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        all.forEach { FilterChip(selected == it, { pick(it) }, { Text(it) }, Modifier.padding(end = 6.dp), shape = RoundedCornerShape(50)) }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("mc", 0) }
    var token by remember { mutableStateOf(prefs.getString("token", "")!!) }
    var nav by remember { mutableStateOf("Dashboard") }
    val work = remember { File(ctx.filesDir, "workspace").apply { mkdirs() } }
    val s = remember(token) { GitState() }
    if (token.isEmpty()) {
        var input by remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.logo), "MasterCode", Modifier.size(140.dp))
            McCard {
                Text("Masuk ke MasterCode", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Token hanya disimpan di HP ini", color = Muted)
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("GitHub token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Button({ token = input.trim(); prefs.edit().putString("token", token).apply() }, Modifier.fillMaxWidth(), enabled = input.isNotBlank()) { Text("Login dengan token") }
            }
            Text("by AdityaDevID • github.com/AdityaDevID", color = Muted, fontSize = 12.sp)
        }
    } else {
        val api = remember(token) { Api(token) }
        Column {
            Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(40.dp).clip(CircleShape))
                Text("  MasterCode", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                TextButton({ prefs.edit().clear().apply(); token = ""; nav = "Dashboard" }) { Text("Logout") }
            }
            HorizontalDivider()
            Box(Modifier.weight(1f)) {
                when {
                    nav == "Terminal" -> Terminal()
                    s.repo.isNotEmpty() -> RepoScreen(api, s, work)
                    nav == "Jelajah" -> Explore(api, s)
                    else -> Dashboard(api, s)
                }
            }
            NavigationBar(containerColor = Panel) {
                listOf("Dashboard" to "⌂", "Jelajah" to "⌕", "Terminal" to ">_").forEach { (n, icon) ->
                    NavigationBarItem(nav == n, {
                        // jangan buang editan yang belum di-commit
                        if (n != "Terminal" && (s.file == null || s.text == s.original)) { s.repo = ""; s.file = null }
                        nav = n
                    }, { Text(icon, fontSize = 18.sp) }, label = { Text(n) })
                }
            }
        }
    }
}

class GitState {
    var repo by mutableStateOf("")
    var path by mutableStateOf("")
    var file by mutableStateOf<String?>(null)
    var sha = ""
    var original = ""
    var text by mutableStateOf("")
    var tab by mutableStateOf("File")
    var branch by mutableStateOf("")
    fun open(name: String) { path = ""; branch = ""; tab = "File"; file = null; repo = name }
}

@Composable
fun RepoScreen(api: Api, s: GitState, work: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    // remember(key): daftar lama langsung dibuang saat pindah folder (penyebab crash)
    var rows by remember(s.repo, s.path, s.branch) { mutableStateOf(listOf<JSONObject>()) }
    val query = if (s.branch.isEmpty()) "" else "?ref=${s.branch}"

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_SHORT).show()
    fun go(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; error = ""
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "Gagal" }
            busy = false
        }
    }
    LaunchedEffect(s.repo, s.path, s.branch, reload) {
        error = ""
        try {
            rows = api.list(api.contents(s.repo, s.path) + query).sortedBy { it.optString("type") + it.optString("name") }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (!(e is ApiError && e.code == 404 && s.path.isEmpty())) error = e.message ?: "Gagal"
        }
    }
    fun back() {
        val close: () -> Unit = {
            when {
                s.file != null -> { s.file = null; reload++ }
                s.tab != "File" -> s.tab = "File"
                s.path.isNotEmpty() -> s.path = s.path.substringBeforeLast('/', "")
                else -> s.repo = ""
            }
        }
        if (s.file != null && s.text != s.original) confirm = "Buang perubahan?" to close else close()
    }
    BackHandler { back() }
    confirm?.let { (title, action) ->
        AlertDialog({ confirm = null }, { TextButton({ confirm = null; action() }) { Text("Ya") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Batal") } }, title = { Text(title) })
    }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ back() }) { Text("←", fontSize = 20.sp) }
            Column(Modifier.weight(1f)) {
                Text(s.repo, fontWeight = FontWeight.Bold, maxLines = 1)
                Text("⑂ ${s.branch.ifEmpty { "default" }}  /${s.file ?: s.path}", color = Muted, fontSize = 12.sp, maxLines = 1)
            }
            TextButton({ go { api.call("/user/starred/${s.repo}", "PUT"); toast("Diberi bintang") } }) { Text("★ Star") }
            TextButton({ go { api.call("/repos/${s.repo}/forks", "POST"); toast("Fork dibuat") } }) { Text("⑂ Fork") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        val file = s.file
        if (file != null) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Button({ go {
                    val body = JSONObject().put("message", name.ifBlank { "Update $file via MasterCode" })
                        .put("content", Base64.encodeToString(s.text.toByteArray(), Base64.NO_WRAP))
                    if (s.sha.isNotEmpty()) body.put("sha", s.sha)
                    if (s.branch.isNotEmpty()) body.put("branch", s.branch)
                    val sent = s.text
                    val res = JSONObject(api.call(api.contents(s.repo, file), "PUT", body))
                    s.sha = res.getJSONObject("content").getString("sha"); s.original = sent; toast("Ter-commit")
                } }, enabled = !busy) { Text("Commit") }
                TextButton({
                    File(work, file.substringAfterLast('/')).writeText(s.text); toast("Disimpan ke workspace")
                }) { Text("Simpan lokal") }
                if (s.sha.isNotEmpty()) TextButton({ confirm = "Hapus $file?" to { go {
                    api.call(api.contents(s.repo, file), "DELETE", JSONObject().put("message", "Delete $file").put("sha", s.sha).apply { if (s.branch.isNotEmpty()) put("branch", s.branch) })
                    s.file = null; reload++
                } } }) { Text("Hapus") }
            }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Pesan commit") }, singleLine = true)
            OutlinedTextField(s.text, { s.text = it }, Modifier.fillMaxSize(), textStyle = mono)
        } else {
            Chips(listOf("File", "README", "Commits", "Branch", "Issues", "PR", "Releases", "Actions", "Secrets", "Kolab", "Setting"), s.tab) { s.tab = it }
            when (s.tab) {
                "File" -> LazyColumn {
                    item {
                        UploadBar(api, s) { reload++ }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Text("Nama file baru") }, singleLine = true)
                            TextButton({
                                val n = name.trim()
                                if (n.isNotEmpty()) { s.sha = ""; s.original = ""; s.text = ""; s.file = if (s.path.isEmpty()) n else "${s.path}/$n"; name = "" }
                            }) { Text("Buat") }
                        }
                    }
                    items(rows) { r ->
                        McCard({
                            if (r.optString("type") == "dir") s.path = r.optString("path") else go {
                                val f = JSONObject(api.call(api.contents(s.repo, r.optString("path")) + query))
                                if (f.optString("encoding") != "base64") throw Exception("File terlalu besar (>1 MB)")
                                val bytes = Base64.decode(f.getString("content"), Base64.DEFAULT)
                                val text = String(bytes)
                                if (0.toByte() in bytes || !text.toByteArray().contentEquals(bytes)) throw Exception("File biner tidak bisa diedit")
                                s.sha = f.getString("sha"); s.original = text; s.text = text; s.file = r.optString("path")
                            }
                        }) { Text((if (r.optString("type") == "dir") "📁  " else "📄  ") + r.optString("name")) }
                    }
                }
                "README", "Secrets", "Setting" -> key(s.tab) { Extra(api, s) }
                else -> key(s.tab) { RepoTab(api, s) }
            }
        }
    }
}
