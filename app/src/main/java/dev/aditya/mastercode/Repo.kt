package dev.aditya.mastercode

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private class Item(val label: String, val assetUrl: String? = null, val action: (suspend () -> Unit)? = null)

private fun json(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }

@Composable
fun RepoTab(api: Api, s: GitState) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(listOf<Item>()) }
    var input by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<Item?>(null) }
    var busy by remember { mutableStateOf(false) }
    val r = "/repos/${s.repo}"
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var assetUrl by remember { mutableStateOf("") }
    val tab = s.tab
    fun go(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            try { block(); msg = "Berhasil"; reload++ } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
            busy = false
        }
    }
    suspend fun base() = s.branch.ifEmpty { JSONObject(api.call(r)).getString("default_branch") }

    val asset = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { u ->
        if (u != null) go { uploadAsset(ctx, api.token, assetUrl, u) }
    }

    LaunchedEffect(tab, reload) {
        items = emptyList()
        try {
            items = when (tab) {
                "Commits" -> api.list("$r/commits?per_page=50&sha=${s.branch}").map {
                    val c = it.getJSONObject("commit")
                    Item("${it.getString("sha").take(7)}  ${c.getString("message")}\n${c.getJSONObject("author").getString("name")}")
                }
                "Branch" -> api.list("$r/branches?per_page=100").map { b ->
                    val n = b.getString("name")
                    Item("Pakai $n") { s.branch = n }
                }
                "Issues" -> api.list("$r/issues?per_page=100").filter { !it.has("pull_request") }.map {
                    val n = it.getInt("number")
                    Item("Tutup #$n ${it.getString("title")}") { api.call("$r/issues/$n", "PATCH", json("state" to "closed")) }
                }
                "PR" -> api.list("$r/pulls?per_page=100").map {
                    val n = it.getInt("number")
                    Item("Merge #$n ${it.getString("title")}") { api.call("$r/pulls/$n/merge", "PUT", JSONObject()) }
                }
                "Releases" -> api.list("$r/releases").map { Item("${it.getString("tag_name")}  (${it.getJSONArray("assets").length()} file)\nKetuk untuk upload asset", it.getString("upload_url")) }
                "Actions" -> {
                    val a: JSONArray = JSONObject(api.call("$r/actions/runs?per_page=30")).getJSONArray("workflow_runs")
                    List(a.length()) { a.getJSONObject(it) }.map {
                        val id = it.getLong("id")
                        Item("Ulangi: ${it.getString("name")} #${it.getInt("run_number")} • ${it.getString("status")} ${it.optString("conclusion")}") { api.call("$r/actions/runs/$id/rerun", "POST") }
                    }
                }
                else -> api.list("$r/collaborators").map {
                    val n = it.getString("login")
                    Item("Hapus akses $n") { api.call("$r/collaborators/$n", "DELETE") }
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { msg = e.message ?: "Gagal" }
    }

    val hint = mapOf("Branch" to "Nama branch baru", "Issues" to "Judul issue", "PR" to "Branch asal PR", "Releases" to "Tag baru, mis. v1.0", "Kolab" to "Username")[tab]
    confirm?.let { item ->
        AlertDialog({ confirm = null }, { TextButton({ confirm = null; go { item.action!!() } }) { Text("Ya") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Batal") } }, title = { Text(item.label) })
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (msg.isNotEmpty()) Text(msg)
    if (hint != null) Row {
        OutlinedTextField(input, { input = it }, Modifier.weight(1f), label = { Text(hint) }, singleLine = true)
        TextButton({
            val v = input.trim()
            if (v.isNotEmpty()) go {
                when (tab) {
                    "Branch" -> {
                        val sha = JSONObject(api.call("$r/git/ref/heads/${base()}")).getJSONObject("object").getString("sha")
                        api.call("$r/git/refs", "POST", json("ref" to "refs/heads/$v", "sha" to sha))
                    }
                    "Issues" -> api.call("$r/issues", "POST", json("title" to v))
                    "PR" -> api.call("$r/pulls", "POST", json("title" to "Merge $v", "head" to v, "base" to base()))
                    "Releases" -> api.call("$r/releases", "POST", json("tag_name" to v, "name" to v, "target_commitish" to base()))
                    else -> api.call("$r/collaborators/$v", "PUT", JSONObject())
                }
                input = ""
            }
        }, enabled = !busy) { Text("Buat") }
    }
    LazyColumn {
        items(items) { item ->
            OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(enabled = (item.action != null || item.assetUrl != null) && !busy) {
                if (item.assetUrl != null) { assetUrl = item.assetUrl; asset.launch("*/*") }
                else if (tab == "Branch") { s.branch = item.label.removePrefix("Pakai "); s.path = ""; s.tab = "File" } else confirm = item
            }) { Text(item.label, Modifier.padding(12.dp)) }
        }
    }
}
