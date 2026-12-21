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
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFF006CFF), onPrimary = Color.White, background = Color(0xFF0D1117), surface = Color(0xFF0D1117), surfaceVariant = Color(0xFF161B22), outline = Color(0xFF30363D))) {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) { App() }
            }
        }
    }
}

val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)

@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("mc", 0) }
    var token by remember { mutableStateOf(prefs.getString("token", "")!!) }
    var terminal by remember { mutableStateOf(false) }
    val work = remember { File(ctx.filesDir, "workspace").apply { mkdirs() } }

    if (token.isEmpty()) {
        var input by remember { mutableStateOf("") }
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("MasterCode", style = MaterialTheme.typography.headlineLarge)
            Text("by AdityaDevID • token hanya disimpan di HP ini")
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("GitHub token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            Button({ token = input.trim(); prefs.edit().putString("token", token).apply() }, enabled = input.isNotBlank()) { Text("Login") }
        }
        return
    }
    Column {
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton({ terminal = false }) { Text("GitHub") }
            TextButton({ terminal = true }) { Text("Terminal") }
            Spacer(Modifier.weight(1f))
            TextButton({ prefs.edit().clear().apply(); token = "" }) { Text("Logout") }
        }
        val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        // GitHub tetap hidup agar editan tidak hilang saat pindah ke Terminal
        Box(Modifier.weight(1f)) {
            val gh = remember(token) { GitState() }
            if (terminal) Terminal() else holder.SaveableStateProvider("gh") { GitHub(Api(token), gh, work) }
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
    var issues by mutableStateOf(false)
    var tab by mutableStateOf("File")
    var branch by mutableStateOf("")
}

@Composable
fun GitHub(api: Api, s: GitState, work: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(listOf<JSONObject>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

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
        rows = emptyList(); error = ""; busy = true
        try {
            rows = when {
                s.repo.isEmpty() -> {
                    val all = mutableListOf<JSONObject>()
                    var page = 1
                    do { val r = api.list("/user/repos?sort=updated&per_page=100&page=${page++}"); all += r } while (r.size == 100)
                    all
                }
                s.issues -> api.list("/repos/${s.repo}/issues?per_page=100")
                else -> api.list(api.contents(s.repo, s.path) + if (s.branch.isEmpty()) "" else "?ref=${s.branch}").sortedBy { it.getString("type") + it.getString("name") }
            }
        } catch (e: CancellationException) { throw e } catch (e: ApiError) {
            if (!(e.code == 404 && s.repo.isNotEmpty() && s.path.isEmpty())) error = e.message!!
        } catch (e: Exception) { error = e.message ?: "Gagal" }
        busy = false
    }

    fun back() {
        val close: () -> Unit = {
            when {
                s.file != null -> { s.file = null; reload++ }
                s.issues -> s.issues = false
                s.path.isNotEmpty() -> s.path = s.path.substringBeforeLast('/', "")
                else -> { s.repo = ""; s.branch = ""; s.tab = "File" }
            }
        }
        if (s.file != null && s.text != s.original) confirm = "Buang perubahan?" to close else close()
    }
    BackHandler(s.repo.isNotEmpty()) { back() }

    confirm?.let { (title, action) ->
        AlertDialog({ confirm = null }, { TextButton({ confirm = null; action() }) { Text("Ya") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Batal") } }, title = { Text(title) })
    }

    Column(Modifier.padding(horizontal = 12.dp)) {
        if (s.repo.isNotEmpty()) Row {
            TextButton({ back() }) { Text("←") }
            Text("${s.repo}/${s.file ?: s.path}", Modifier.weight(1f).padding(top = 12.dp), maxLines = 1)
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
            return@Column
        }
        if (s.repo.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("File", "Commits", "Branch", "Issues", "PR", "Releases", "Actions", "Kolab").forEach {
                    FilterChip(s.tab == it, { s.tab = it }, { Text(it) }, Modifier.padding(end = 6.dp))
                }
            }
            if (s.branch.isNotEmpty()) Text("Branch: ${s.branch}")
            if (s.tab != "File") { key(s.tab) { RepoTab(api, s) }; return@Column }
        }
        Row {
            OutlinedTextField(name, { name = it }, Modifier.weight(1f), singleLine = true,
                label = { Text(if (s.repo.isEmpty()) "Nama repo baru (private)" else if (s.issues) "Judul issue baru" else "Nama file baru") })
            TextButton({
                val n = name.trim()
                if (n.isEmpty()) return@TextButton
                if (s.repo.isNotEmpty() && !s.issues) {
                    val p = if (s.path.isEmpty()) n else "${s.path}/$n"
                    s.sha = ""; s.original = ""; s.text = ""; s.file = p; name = ""
                } else go {
                    if (s.issues) api.call("/repos/${s.repo}/issues", "POST", JSONObject().put("title", n))
                    else api.call("/user/repos", "POST", JSONObject().put("name", n).put("private", true).put("auto_init", true))
                    name = ""; reload++
                }
            }, enabled = !busy) { Text("Buat") }
        }
        if (s.repo.isNotEmpty()) UploadBar(api, s) { reload++ }
        LazyColumn {
            items(rows) { r ->
                val label = when {
                    s.repo.isEmpty() -> r.getString("full_name")
                    s.issues -> "#${r.getInt("number")} ${r.getString("title")}"
                    else -> (if (r.getString("type") == "dir") "📁 " else "📄 ") + r.getString("name")
                }
                Text(label, Modifier.fillMaxWidth().clickable(enabled = !busy && !s.issues) {
                    name = ""
                    when {
                        s.repo.isEmpty() -> { s.path = ""; s.repo = label }
                        r.getString("type") == "dir" -> s.path = r.getString("path")
                        else -> go {
                            val f = JSONObject(api.call(api.contents(s.repo, r.getString("path")) + if (s.branch.isEmpty()) "" else "?ref=${s.branch}"))
                            if (f.optString("encoding") != "base64") throw Exception("File terlalu besar (>1 MB) atau bukan file biasa")
                            val bytes = Base64.decode(f.getString("content"), Base64.DEFAULT)
                            val t = String(bytes)
                            if (!t.toByteArray().contentEquals(bytes) || 0.toByte() in bytes) throw Exception("File biner tidak bisa diedit")
                            s.sha = f.getString("sha"); s.original = t; s.text = t; s.file = r.getString("path")
                        }
                    }
                }.padding(vertical = 14.dp))
                HorizontalDivider()
            }
        }
    }
}

