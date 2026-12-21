package dev.aditya.mastercode

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
private fun arr(a: JSONArray) = List(a.length()) { a.getJSONObject(it) }

@Composable
private fun RepoCard(r: JSONObject, open: () -> Unit) = McCard(open) {
    Text(r.str("full_name"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    if (r.str("description").isNotEmpty()) Text(r.str("description"), color = Muted, maxLines = 2, fontSize = 13.sp)
    Text("● ${r.str("language").ifEmpty { "—" }}   ★ ${r.optInt("stargazers_count")}   ⑂ ${r.optInt("forks_count")}   ${if (r.optBoolean("private")) "Private" else "Public"}", color = Muted, fontSize = 12.sp)
}

@Composable
fun Dashboard(api: Api, s: GitState) {
    var repos by remember { mutableStateOf(listOf<JSONObject>()) }
    var me by remember { mutableStateOf("") }
    var q by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("Semua") }
    var msg by remember { mutableStateOf("Memuat...") }
    var fresh by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        try {
            me = JSONObject(api.call("/user")).getString("login")
            var page = 1
            do { val part = api.list("/user/repos?sort=updated&per_page=100&page=${page++}"); repos = repos + part } while (part.size == 100)
            msg = ""
        } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
    }
    fun match(r: JSONObject, f: String) = when (f) {
        "Private" -> r.optBoolean("private")
        "Bintang" -> r.optInt("stargazers_count") > 0
        "Collaboration" -> r.getJSONObject("owner").str("login") != me
        else -> true
    }
    val shown = repos.filter { match(it, filter) && it.str("full_name").contains(q, true) }
    LazyColumn(Modifier.padding(horizontal = 12.dp)) {
        item {
            McCard {
                Text("Halo, $me 👋", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Kelola repository GitHub kamu", color = Muted)
            }
            listOf("Semua", "Private", "Bintang", "Collaboration").chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { f ->
                        McCard({ filter = f }, Modifier.weight(1f)) {
                            Text("${repos.count { match(it, f) }}", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text(if (f == "Semua") "Repository" else f, color = if (filter == f) MaterialTheme.colorScheme.primary else Muted)
                        }
                    }
                }
            }
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), label = { Text("Cari repository") }, singleLine = true)
            Row {
                OutlinedTextField(fresh, { fresh = it }, Modifier.weight(1f), label = { Text("Repo baru (private)") }, singleLine = true)
                TextButton({ scope.launch {
                    try { s.open(JSONObject(api.call("/user/repos", "POST", JSONObject().put("name", fresh.trim()).put("auto_init", true).put("private", true))).getString("full_name")) }
                    catch (e: Exception) { msg = e.message ?: "Gagal" }
                } }, enabled = fresh.isNotBlank()) { Text("Buat") }
            }
            if (msg.isNotEmpty()) Text(msg)
        }
        items(shown) { r -> RepoCard(r) { s.open(r.str("full_name")) } }
    }
}

@Composable
fun Explore(api: Api, s: GitState) {
    var tab by remember { mutableStateOf("Notifikasi") }
    var q by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf("") }
    var rows by remember(tab, sent) { mutableStateOf(listOf<JSONObject>()) }
    var msg by remember(tab, sent) { mutableStateOf("") }
    val search = tab.startsWith("Cari")
    LaunchedEffect(tab, sent) {
        try {
            val e = android.net.Uri.encode(sent)
            rows = when (tab) {
                "Notifikasi" -> api.list("/notifications")
                "Starred" -> api.list("/user/starred?per_page=100")
                "Gists" -> api.list("/gists")
                "Organisasi" -> api.list("/user/orgs")
                "Followers" -> api.list("/user/followers?per_page=100")
                "Following" -> api.list("/user/following?per_page=100")
                "Profil" -> listOf(JSONObject(api.call("/user")))
                else -> if (sent.isEmpty()) emptyList() else arr(JSONObject(api.call("/search/${if (tab == "Cari Repo") "repositories" else "users"}?q=$e")).getJSONArray("items"))
            }
            if (rows.isEmpty() && !search) msg = "Kosong"
        } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
    }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Chips(listOf("Notifikasi", "Cari Repo", "Cari User", "Starred", "Gists", "Organisasi", "Followers", "Following", "Profil"), tab) { tab = it; sent = ""; q = "" }
        if (search) Row {
            OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true)
            TextButton({ sent = q.trim() }) { Text("Cari") }
        }
        if (msg.isNotEmpty()) Text(msg)
        LazyColumn {
            items(rows) { r ->
                when {
                    r.has("full_name") -> RepoCard(r) { s.open(r.str("full_name")) }
                    r.has("subject") -> McCard({ s.open(r.getJSONObject("repository").str("full_name")) }) {
                        Text(r.getJSONObject("subject").str("title"))
                        Text(r.getJSONObject("repository").str("full_name"), color = Muted)
                    }
                    else -> McCard {
                        Text(r.str("login").ifEmpty { r.str("description").ifEmpty { "Gist" } }, fontWeight = FontWeight.Bold)
                        val info = listOf(r.str("name"), r.str("bio"), r.optJSONObject("files")?.keys()?.asSequence()?.joinToString() ?: "")
                        Text(info.filter { it.isNotEmpty() }.joinToString("\n"), color = Muted)
                    }
                }
            }
        }
    }
}

@Composable
fun Extra(api: Api, s: GitState) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("Memuat...") }
    var secrets by remember { mutableStateOf(listOf<String>()) }
    var input by remember { mutableStateOf("") }
    val r = "/repos/${s.repo}"
    fun go(block: suspend () -> Unit) { scope.launch { try { block() } catch (e: Exception) { text = e.message ?: "Gagal" } } }
    LaunchedEffect(Unit) {
        go {
            when (s.tab) {
                "README" -> text = String(android.util.Base64.decode(JSONObject(api.call("$r/readme")).getString("content"), 0))
                "Secrets" -> { secrets = arr(JSONObject(api.call("$r/actions/secrets")).getJSONArray("secrets")).map { it.str("name") }; text = "${secrets.size} secret" }
                else -> { val j = JSONObject(api.call(r)); input = j.str("description"); text = if (j.optBoolean("private")) "Private" else "Public" }
            }
        }
    }
    LazyColumn {
        item {
            McCard { Text(text) }
            if (s.tab == "Setting") {
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Deskripsi") })
                Button({ go { api.call(r, "PATCH", JSONObject().put("description", input)); text = "Deskripsi disimpan" } }) { Text("Simpan") }
                OutlinedButton({ go { val p = !JSONObject(api.call(r)).getBoolean("private"); api.call(r, "PATCH", JSONObject().put("private", p)); text = if (p) "Private" else "Public" } }) { Text("Ubah Public / Private") }
                var sure by remember { mutableStateOf("") }
                OutlinedTextField(sure, { sure = it }, Modifier.fillMaxWidth(), label = { Text("Ketik ${s.repo} untuk hapus") })
                Button({ go { api.call(r, "DELETE"); s.repo = "" } }, enabled = sure == s.repo) { Text("Hapus repository") }
            }
        }
        items(secrets) { n -> McCard { Text(n) } }
    }
}
