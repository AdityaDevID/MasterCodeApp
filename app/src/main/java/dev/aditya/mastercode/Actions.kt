// Panel Actions (run workflow + form input dari yml) dan Release
package dev.aditya.mastercode

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private class Input(val name: String, var desc: String = "", var def: String = "", var type: String = "string", var required: Boolean = false, val options: MutableList<String> = mutableListOf())

private const val STARTER = """name: Test
on:
  workflow_dispatch:
    inputs:
      pesan:
        description: Pesan untuk ditampilkan
        required: false
        default: halo
jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - run: echo "${'$'}PESAN"
        env:
          PESAN: ${'$'}{{ inputs.pesan }}
"""

// membaca blok on.workflow_dispatch.inputs berdasarkan indentasi
private fun parseInputs(yml: String): List<Input> {
    val lines = yml.lines().filter { it.isNotBlank() && !it.trim().startsWith("#") }
    fun ind(s: String) = s.indexOfFirst { it != ' ' }
    fun clean(s: String) = s.trim().removeSurrounding("\"").removeSurrounding("'")
    var i = lines.indexOfFirst { it.trim().startsWith("workflow_dispatch") }
    if (i < 0) return emptyList()
    val base = ind(lines[i++])
    while (i < lines.size && ind(lines[i]) > base && lines[i].trim() != "inputs:") i++
    if (i >= lines.size || lines[i].trim() != "inputs:") return emptyList()
    val top = ind(lines[i++])
    val out = mutableListOf<Input>()
    var level = -1
    while (i < lines.size && ind(lines[i]) > top) {
        val l = lines[i++]; val t = l.trim()
        if (level < 0) level = ind(l)
        if (ind(l) == level) { out.add(Input(t.substringBefore(':'))); continue }
        val cur = out.lastOrNull() ?: continue
        val v = clean(t.substringAfter(':', ""))
        when {
            t.startsWith("- ") -> cur.options.add(clean(t.drop(2)))
            t.startsWith("description:") -> cur.desc = v
            t.startsWith("default:") -> cur.def = v
            t.startsWith("type:") -> cur.type = v
            t.startsWith("required:") -> cur.required = v == "true"
            t.startsWith("options:") && v.startsWith("[") -> v.trim('[', ']').split(',').forEach { cur.options.add(clean(it)) }
        }
    }
    return out
}

@Composable
private fun Full(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Base).padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold)
                Box(Modifier.clickable(onClick = close).padding(8.dp)) { Ic(Fa.Xmark, Muted, 16.dp) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), content = content)
        }
    }

@Composable
private fun Field(label: String, value: String, single: Boolean = true, change: (String) -> Unit) {
    Text(label, Modifier.padding(top = 8.dp), color = Muted, fontSize = 12.sp)
    McInput(value, change, Modifier.fillMaxWidth(), singleLine = single)
}

@Composable
private fun Select(value: String, all: List<String>, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        McButton({ open = true }, Modifier.fillMaxWidth(), ghost = true) { Text("$value  ▾") }
        DropdownMenu(open, { open = false }) { all.forEach { o -> DropdownMenuItem({ Text(o) }, { open = false; pick(o) }) } }
    }
}

@Composable
private fun Check(label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(on, change); Text(label, fontSize = 13.sp, color = Color.White) }

@Composable
fun ActionsPanel(api: Api, s: GitState) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val r = "/repos/${s.repo}"
    var flows by remember { mutableStateOf<List<JSONObject>?>(null) }
    var sel by remember { mutableStateOf<JSONObject?>(null) }
    var runs by remember { mutableStateOf(listOf<JSONObject>()) }
    var inputs by remember { mutableStateOf<List<Input>?>(null) }
    val values = remember { mutableStateMapOf<String, String>() }
    var creating by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    fun go(block: suspend () -> Unit) { scope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
    } }
    fun arr(path: String, key: String, text: String) = JSONObject(text).getJSONArray(key).let { a -> List(a.length()) { a.getJSONObject(it) } }
    LaunchedEffect(reload) {
        try {
            val f = arr("", "workflows", api.call("$r/actions/workflows?per_page=100"))
            flows = f
            sel = f.firstOrNull { it.getLong("id") == sel?.getLong("id") } ?: f.firstOrNull()
            do {
                runs = arr("", "workflow_runs", api.call("$r/actions/runs?per_page=20"))
                delay(5000)
            } while (runs.any { it.getString("status") != "completed" })
        } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (msg.isNotEmpty()) Text(msg, color = Color(0xFFFDE047), fontSize = 12.sp)
        val list = flows
        if (list == null) Text("Memuat workflow...", color = Muted)
        else if (list.isEmpty()) Text("Repo ini belum punya GitHub Actions workflow.", color = Muted, fontSize = 13.sp)
        else {
            Select(sel?.getString("name") ?: "", list.map { it.getString("name") }) { n -> sel = list.first { it.getString("name") == n } }
            McButton({ go {
                val yml = JSONObject(api.call(api.contents(s.repo, sel!!.getString("path")) + "?ref=${s.branch}")).getString("content")
                val text = String(android.util.Base64.decode(yml, 0))
                check(text.contains("workflow_dispatch")) { "Workflow ini belum punya trigger workflow_dispatch. Tambahkan di file yml." }
                val p = parseInputs(text)
                values.clear()
                p.forEach { values[it.name] = it.def.ifEmpty { if (it.type == "boolean") "false" else it.options.firstOrNull() ?: "" } }
                inputs = p
            } }, Modifier.fillMaxWidth()) { Text("Run workflow") }
        }
        McButton({ creating = true }, Modifier.fillMaxWidth(), ghost = true) { Text("+ Buat workflow baru") }
        runs.forEach { run ->
            val done = run.getString("status") == "completed"
            val state = if (done) run.optString("conclusion") else run.getString("status")
            McCard({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(run.getString("html_url")))) }) {
                Text("${run.getString("name")} #${run.getInt("run_number")}", color = Color.White, fontSize = 13.sp)
                Text("$state • ${run.optString("head_branch")} • ketuk untuk lihat log", fontSize = 11.sp,
                    color = when (state) { "success" -> Color(0xFF4ADE80); "failure" -> Color(0xFFF87171); else -> Color(0xFFFDE047) })
                if (done) Text("Ulangi", Modifier.clickable { go { api.call("$r/actions/runs/${run.getLong("id")}/rerun", "POST"); delay(2000); reload++ } }.padding(top = 6.dp), color = Accent, fontSize = 12.sp)
            }
        }
    }
    inputs?.let { p ->
        Full("Run: ${sel?.getString("name")}", { inputs = null }) {
            Text("Branch: ${s.branch}", color = Muted, fontSize = 12.sp)
            p.forEach { i ->
                val label = i.desc.ifEmpty { i.name } + if (i.required) " *" else ""
                val v = values[i.name] ?: ""
                if (i.type == "boolean") Check(label, v == "true") { values[i.name] = it.toString() }
                else if (i.options.isNotEmpty()) { Text(label, color = Muted, fontSize = 12.sp); Select(v, i.options) { values[i.name] = it } }
                else Field(label, v) { values[i.name] = it }
            }
            McButton({ go {
                val body = JSONObject().put("ref", s.branch)
                if (p.isNotEmpty()) body.put("inputs", JSONObject().apply { values.forEach { (k, v) -> if (v.isNotEmpty()) put(k, v) } })
                api.call("$r/actions/workflows/${sel!!.getLong("id")}/dispatches", "POST", body)
                inputs = null; msg = "Workflow dijalankan"; delay(3000); reload++
            } }, Modifier.fillMaxWidth(), enabled = p.none { it.required && values[it.name].isNullOrBlank() }) { Text("Jalankan") }
            if (msg.isNotEmpty()) Text(msg, color = Color(0xFFFDE047), fontSize = 12.sp)
        }
    }
    if (creating) {
        var name by remember { mutableStateOf("test.yml") }
        var yml by remember { mutableStateOf(STARTER) }
        Full("Buat workflow", { creating = false }) {
            Field("Nama file (.github/workflows/)", name) { name = it }
            Field("Isi yml", yml, false) { yml = it }
            McButton({ go {
                val body = JSONObject().put("message", "Add workflow $name via MasterCode").put("branch", s.branch)
                    .put("content", android.util.Base64.encodeToString(yml.toByteArray(), android.util.Base64.NO_WRAP))
                api.call(api.contents(s.repo, ".github/workflows/${name.trim()}"), "PUT", body)
                creating = false; msg = "Workflow dibuat. Muncul di daftar kalau ada di default branch."; delay(3000); reload++
            } }, Modifier.fillMaxWidth(), enabled = name.endsWith(".yml") || name.endsWith(".yaml")) { Text("Commit workflow") }
            if (msg.isNotEmpty()) Text(msg, color = Color(0xFFFDE047), fontSize = 12.sp)
        }
    }
}

@Composable
fun ReleasePanel(api: Api, s: GitState) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val r = "/repos/${s.repo}"
    var list by remember { mutableStateOf(listOf<JSONObject>()) }
    var form by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        try { list = api.list("$r/releases?per_page=50") } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        McButton({ form = true }, Modifier.fillMaxWidth()) { Text("+ Buat release") }
        if (msg.isNotEmpty()) Text(msg, fontSize = 12.sp, color = Color(0xFFFDE047))
        list.forEach { x ->
            McCard({ ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(x.getString("html_url")))) }) {
                Text(x.getString("tag_name") + if (x.optBoolean("draft")) "  (draft)" else if (x.optBoolean("prerelease")) "  (pre-release)" else "", color = Color.White, fontSize = 14.sp)
                val assets = x.getJSONArray("assets")
                for (k in 0 until assets.length()) assets.getJSONObject(k).let { Text("${it.getString("name")} • ${it.getInt("download_count")} unduhan", color = Muted, fontSize = 11.sp) }
            }
        }
    }
    if (form) {
        var tag by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        var target by remember { mutableStateOf(s.branch) }
        var branches by remember { mutableStateOf(listOf(s.branch)) }
        var pre by remember { mutableStateOf(false) }
        var draft by remember { mutableStateOf(false) }
        var latest by remember { mutableStateOf(true) }
        var preview by remember { mutableStateOf(false) }
        var files by remember { mutableStateOf(listOf<Uri>()) }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { files = it }
        LaunchedEffect(Unit) { runCatching { branches = api.list("$r/branches?per_page=100").map { it.getString("name") } } }
        Full("Buat release", { if (!busy) form = false }) {
            Chips(listOf("Tulis", "Preview"), if (preview) "Preview" else "Tulis") { preview = it == "Preview" }
            if (preview) McCard {
                Text(name.ifBlank { tag.ifBlank { "(belum ada tag)" } }, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                body.lines().forEach { l ->
                    val head = l.startsWith("#")
                    Text(if (head) l.trimStart('#', ' ') else if (l.startsWith("- ")) "• ${l.drop(2)}" else l,
                        color = Color.White, fontSize = if (head) 17.sp else 13.sp, fontWeight = if (head) FontWeight.Bold else FontWeight.Normal)
                }
            } else {
                Field("Tag, contoh: v1.0.0", tag) { tag = it }
                Field("Judul release (opsional)", name) { name = it }
                Text("Target branch", color = Muted, fontSize = 12.sp)
                Select(target, branches) { target = it }
                Field("Apa yang baru di versi ini...", body, false) { body = it }
                Check("Pre-release", pre) { pre = it }
                Check("Simpan sebagai draft", draft) { draft = it }
                Check("Jadikan latest", latest) { latest = it }
                McButton({ pick.launch("*/*") }, Modifier.fillMaxWidth(), ghost = true) { Text(if (files.isEmpty()) "Pilih file asset" else "${files.size} file dipilih") }
            }
            McButton({ busy = true; msg = "Membuat release..."; scope.launch {
                try {
                    val made = JSONObject(api.call("$r/releases", "POST", JSONObject().put("tag_name", tag.trim()).put("name", name.ifBlank { tag.trim() })
                        .put("body", body).put("target_commitish", target).put("prerelease", pre).put("draft", draft)
                        .put("make_latest", (latest && !pre && !draft).toString())))
                    form = false
                    files.forEachIndexed { n, u -> msg = "Upload asset ${n + 1}/${files.size}"; uploadAsset(ctx, api.token, made.getString("upload_url"), u) }
                    msg = "Release dibuat"
                } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
                busy = false; reload++
            } }, Modifier.fillMaxWidth(), enabled = tag.isNotBlank() && !busy) { Text("Publish release") }
            if (msg.isNotEmpty()) Text(msg, fontSize = 12.sp, color = Color(0xFFFDE047))
        }
    }
}
