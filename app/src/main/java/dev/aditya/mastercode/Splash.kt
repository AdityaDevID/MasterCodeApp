package dev.aditya.mastercode

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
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

@Composable
fun Loader() {
    val t = rememberInfiniteTransition(label = "l")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "s")
    val float by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing)), label = "f")
    Box(Modifier.fillMaxSize().background(Base).drawBehind {
        val step = 32.dp.toPx()
        var x = 0f
        while (x < size.width) { drawLine(Line.copy(alpha = .35f), Offset(x, 0f), Offset(x, size.height)); x += step }
        var y = 0f
        while (y < size.height) { drawLine(Line.copy(alpha = .35f), Offset(0f, y), Offset(size.width, y)); y += step }
    }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(160.dp), contentAlignment = Alignment.Center) {
                listOf(Color(0xFF2F81F7), Color(0xFFA371F7), Color(0xFF3FB950)).forEachIndexed { i, c ->
                    Canvas(Modifier.size((160 - i * 24).dp).rotate(if (i % 2 == 0) spin else -spin)) {
                        drawArc(c, 0f, 110f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
                Image(painterResource(R.drawable.logo), null, Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)))
            }
            Row {
                listOf("{ }", "</>", "=>", "#", ";").forEachIndexed { i, g ->
                    val p = (float + i * .2f) % 1f
                    Text(g, Modifier.padding(8.dp).offset(y = (-18 * p).dp).alpha(1f - p), color = Muted, style = mono)
                }
            }
            Text("MasterCode", color = Color.White, fontSize = 20.sp)
        }
    }
}

private const val RELEASES = "https://github.com/AdityaDevID/MasterCodeApp/releases"

// Loading screen + wajib update: versi dibandingkan dengan tag release terbaru (v1.0.N)
@Composable
fun Root() {
    val ctx = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            val tag = withContext(Dispatchers.IO) {
                runCatching {
                    val c = java.net.URL("https://api.github.com/repos/AdityaDevID/MasterCodeApp/releases/latest").openConnection()
                    c.connectTimeout = 6000; c.readTimeout = 6000
                    JSONObject(c.getInputStream().bufferedReader().readText()).getString("tag_name")
                }.getOrNull()
            }
            @Suppress("DEPRECATION") val mine = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
            if (tag != null && (tag.substringAfterLast('.').toIntOrNull() ?: 0) > mine) update = tag
            delay((1800 - (System.currentTimeMillis() - start)).coerceAtLeast(0))
            ready = true
            delay(15 * 60 * 1000L)
        }
    }
    Crossfade(ready, label = "root") { ok -> if (ok) App() else Loader() }
    if (ready && update.isEmpty()) SupportDialog()
    if (update.isNotEmpty()) AlertDialog({}, {
        McButton({ ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(RELEASES))) }) { Text("Update sekarang") }
    }, title = { Text("Update tersedia $update") }, text = { Text("Versi ini sudah lama. Kamu harus update untuk melanjutkan.") })
}
