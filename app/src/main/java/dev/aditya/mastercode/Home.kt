package dev.aditya.mastercode

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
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
    val blue = Color(0xFF2F81F7)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(36.dp).background(blue.copy(alpha = .15f), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Ic(if (r.optBoolean("private")) Fa.Lock else Fa.Globe, blue)
        }
        Column(Modifier.weight(1f)) {
            Text(r.str("name"), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text("${r.getJSONObject("owner").str("login")} • ${r.str("updated_at").take(10)}", color = Muted, fontSize = 11.sp)
        }
        Ic(Fa.Right, Muted, 11.dp)
    }
    if (r.str("description").isNotEmpty()) Text(r.str("description"), Modifier.padding(top = 8.dp), color = Muted, maxLines = 2, fontSize = 12.sp)
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(r.str("language"), "★ ${r.optInt("stargazers_count")}", "⑂ ${r.optInt("forks_count")}", if (r.optBoolean("private")) "Private" else "Public")
            .filter { it.isNotEmpty() }.forEach { Text(it, Modifier.border(1.dp, Line, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp), color = Muted, fontSize = 11.sp) }
    }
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
    var sort by remember { mutableStateOf("Terbaru") }
    var create by remember { mutableStateOf(false) }
    fun match(r: JSONObject, f: String) = when (f) {
        "Private" -> r.optBoolean("private")
        "Repository" -> r.getJSONObject("owner").str("login") == me
        "Collaboration" -> r.getJSONObject("owner").str("login") != me
        else -> true
    }
    val found = repos.filter { match(it, filter) && it.str("full_name").contains(q, true) }
    val shown = when (sort) {
        "Bintang" -> found.sortedByDescending { it.optInt("stargazers_count") }
        "Nama A–Z" -> found.sortedBy { it.str("name").lowercase() }
        else -> found
    }
    if (create) AlertDialog({ create = false }, {
        McButton({ create = false; scope.launch {
            try { s.open(JSONObject(api.call("/user/repos", "POST", JSONObject().put("name", fresh.trim()).put("auto_init", true).put("private", true))).getString("full_name")) }
            catch (e: Exception) { msg = e.message ?: "Gagal" }
        } }, enabled = fresh.isNotBlank()) { Text("Buat") }
    }, dismissButton = { McButton({ create = false }, ghost = true) { Text("Batal") } },
        title = { Text("Repo baru (private)") }, text = { McInput(fresh, { fresh = it }, Modifier.fillMaxWidth(), placeholder = { Text("nama-repo") }, singleLine = true) })
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    val greet = when (hour) { in 4..10 -> "Selamat pagi"; in 11..14 -> "Selamat siang"; in 15..17 -> "Selamat sore"; else -> "Selamat malam" }
    LazyColumn(Modifier.padding(horizontal = 14.dp)) {
        item {
            val hero = RoundedCornerShape(22.dp)
            Column(Modifier.fillMaxWidth().padding(top = 8.dp).background(Panel.copy(alpha = .6f), hero).border(1.dp, Line, hero).padding(18.dp)) {
                Text("$greet,", color = Muted, fontSize = 13.sp)
                Text(me.ifEmpty { "Developer" }, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text("Pilih project di bawah dan lanjutkan ngodingnya.", Modifier.padding(top = 6.dp, bottom = 10.dp), color = Muted, fontSize = 13.sp)
                McButton({ fresh = ""; create = true }) { Text("+ Repo baru") }
            }
            Spacer(Modifier.height(4.dp))
            listOf("Repository" to repos.size, "Private" to repos.count { it.optBoolean("private") },
                "Bintang" to repos.sumOf { it.optInt("stargazers_count") }, "Collaboration" to repos.count { match(it, "Collaboration") })
                .chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (label, n) ->
                            McCard(modifier = Modifier.weight(1f)) {
                                Text("$n", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                                Text(label, color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            McInput(q, { q = it }, Modifier.fillMaxWidth().padding(top = 6.dp), placeholder = { Text("Cari repository...") }, leadingIcon = { Ic(Fa.Search, Muted, 12.dp) }, singleLine = true)
            Chips(listOf("Semua", "Repository", "Private", "Collaboration"), filter) { filter = it }
            Chips(listOf("Terbaru", "Bintang", "Nama A–Z"), sort) { sort = it }
            if (msg.isNotEmpty()) Text(msg, color = Muted, fontSize = 12.sp)
        }
        items(shown) { r -> RepoCard(r) { s.open(r.str("full_name")) } }
    }
}

@Composable
fun Explore(api: Api, s: GitState, start: String) {
    var tab by remember(start) { mutableStateOf(start) }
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
        if (search) Chips(listOf("Cari Repo", "Cari User"), tab) { tab = it; sent = ""; q = "" }
        else Text(tab, Modifier.padding(vertical = 10.dp), fontWeight = FontWeight.Bold)
        if (search) Row {
            McInput(q, { q = it }, Modifier.weight(1f), singleLine = true)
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
fun Extra(api: Api, s: GitState, section: String) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("Memuat...") }
    var secrets by remember { mutableStateOf(listOf<String>()) }
    var input by remember { mutableStateOf("") }
    val r = "/repos/${s.repo}"
    fun go(block: suspend () -> Unit) { scope.launch { try { block() } catch (e: Exception) { text = e.message ?: "Gagal" } } }
    LaunchedEffect(Unit) {
        go {
            when (section) {
                "README" -> text = String(android.util.Base64.decode(JSONObject(api.call("$r/readme")).getString("content"), 0))
                "Secrets" -> { secrets = arr(JSONObject(api.call("$r/actions/secrets")).getJSONArray("secrets")).map { it.str("name") }; text = "${secrets.size} secret" }
                else -> { val j = JSONObject(api.call(r)); input = j.str("description"); text = if (j.optBoolean("private")) "Private" else "Public" }
            }
        }
    }
    LazyColumn {
        item {
            McCard { Text(text) }
            if (section == "Setting") {
                McInput(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("Deskripsi") })
                McButton({ go { api.call(r, "PATCH", JSONObject().put("description", input)); text = "Deskripsi disimpan" } }) { Text("Simpan") }
                McButton({ go { val p = !JSONObject(api.call(r)).getBoolean("private"); api.call(r, "PATCH", JSONObject().put("private", p)); text = if (p) "Private" else "Public" } }, ghost = true) { Text("Ubah Public / Private") }
                var sure by remember { mutableStateOf("") }
                McInput(sure, { sure = it }, Modifier.fillMaxWidth(), label = { Text("Ketik ${s.repo} untuk hapus") })
                McButton({ go { api.call(r, "DELETE"); s.repo = "" } }, enabled = sure == s.repo) { Text("Hapus repository") }
            }
        }
        items(secrets) { n -> McCard { Text(n) } }
    }
}
