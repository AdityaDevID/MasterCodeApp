// MasterCode by AdityaDevID - github.com/AdityaDevID
package dev.aditya.mastercode

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiError(val code: Int, msg: String) : Exception("$code: $msg")

class Api(val token: String) {
    suspend fun call(path: String, method: String = "GET", body: JSONObject? = null): String = withContext(Dispatchers.IO) {
        val c = URL("https://api.github.com$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        c.useCaches = false
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        if (body != null) {
            c.doOutput = true
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val ok = c.responseCode < 300
        val text = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (!ok) throw ApiError(c.responseCode, runCatching { JSONObject(text).getString("message") }.getOrDefault(text))
        text
    }
    suspend fun list(path: String): List<JSONObject> {
        val a = JSONArray(call(path))
        return List(a.length()) { a.getJSONObject(it) }
    }
    fun contents(repo: String, path: String) = "/repos/$repo/contents/${Uri.encode(path, "/")}"
}
