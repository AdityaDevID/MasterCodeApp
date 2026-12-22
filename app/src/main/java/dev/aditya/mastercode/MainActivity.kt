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
    // ukuran dibuat rapat seperti web, tidak ikut membesar karena setelan font/tampilan HP
    override fun attachBaseContext(base: android.content.Context) {
        val c = android.content.res.Configuration(base.resources.configuration)
        c.fontScale = minOf(c.fontScale, 1f)
        c.densityDpi = (minOf(c.densityDpi, android.util.DisplayMetrics.DENSITY_DEVICE_STABLE) * 0.9f).toInt()
        super.attachBaseContext(base.createConfigurationContext(c))
    }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFF2F81F7), onPrimary = Color.White, background = Base, surface = Base,
                surfaceVariant = Panel, onSurface = Color(0xFFE6EDF3), onSurfaceVariant = Muted, surfaceContainer = Panel, outline = Line, outlineVariant = Line, secondaryContainer = Color(0xFF1F3A63))) {
                val d = Typography()
                val f = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.sora))
                fun TextStyle.web(size: Int) = copy(fontFamily = f, fontSize = size.sp, lineHeight = (size + 6).sp, letterSpacing = 0.sp)
                MaterialTheme(typography = d.copy(bodyLarge = d.bodyLarge.web(14), bodyMedium = d.bodyMedium.web(13), bodySmall = d.bodySmall.web(12),
                    titleLarge = d.titleLarge.web(17), headlineSmall = d.headlineSmall.web(17), labelLarge = d.labelLarge.web(12),
                    labelMedium = d.labelMedium.web(11), headlineLarge = d.headlineLarge.web(24))) {
                    Surface(Modifier.fillMaxSize().safeDrawingPadding()) { Root() }
                }
            }
        }
    }
}

val Base = Color(0xFF0D1117); val Panel = Color(0xFF161B22); val Line = Color(0xFF30363D); val Muted = Color(0xFF8B949E)
val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)

@Composable
fun McCard(onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(17.dp)
    val m = modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape)
        .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Panel, Panel.copy(alpha = .7f)))).border(1.dp, Line, shape)
    Column((if (onClick != null) m.clickable(onClick = onClick) else m).padding(horizontal = 14.dp, vertical = 12.dp), content = content)
}

@Composable
fun Chips(all: List<String>, selected: String, pick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        all.forEach { McChip(it, selected == it) { pick(it) } }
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
    val editing = s.repo.isNotEmpty() && nav != "Terminal"
    if (token.isEmpty()) {
        var input by remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.logo), "MasterCode", Modifier.size(96.dp))
            McCard {
                Text("Masuk ke MasterCode", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Token hanya disimpan di HP ini", color = Muted)
                McInput(input, { input = it }, Modifier.fillMaxWidth(), label = { Text("GitHub token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                McButton({ token = input.trim(); prefs.edit().putString("token", token).apply() }, Modifier.fillMaxWidth(), enabled = input.isNotBlank()) { Text("Login dengan token") }
            }
            Text("by AdityaDevID • github.com/AdityaDevID", color = Muted, fontSize = 12.sp)
        }
    } else {
        val api = remember(token) { Api(token) }
        Column {
            if (!editing) Row(Modifier.fillMaxWidth().background(Base).padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(30.dp).clip(CircleShape))
                Text("  MasterCode", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                TextButton({ prefs.edit().clear().apply(); token = ""; nav = "Dashboard" }) { Text("Logout") }
            }

            Box(Modifier.weight(1f)) {
                when {
                    nav == "Terminal" -> Terminal()
                    s.repo.isNotEmpty() -> Editor(api, s, work) { s.repo = ""; s.file = null }
                    nav == "Jelajah" -> Explore(api, s)
                    else -> Dashboard(api, s)
                }
            }
            if (!editing) {
                HorizontalDivider(color = Line)
                Row(Modifier.fillMaxWidth().background(Panel)) {
                    listOf("Dashboard" to Fa.Book, "Jelajah" to Fa.Search, "Terminal" to Fa.Term).forEach { (n, icon) ->
                        val c = if (nav == n) Accent else Muted
                        Column(Modifier.weight(1f).clickable {
                            // jangan buang editan yang belum di-commit
                            if (n != "Terminal") { s.repo = ""; s.file = null }
                            nav = n
                        }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Ic(icon, c, 15.dp)
                            Text(n, color = c, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

class GitState {
    var repo by mutableStateOf("")
    var path by mutableStateOf("")
    var file by mutableStateOf<String?>(null)
    val docs = mutableStateListOf<Doc>()
    var tab by mutableStateOf("File")
    var branch by mutableStateOf("")
    fun open(name: String) { path = ""; branch = ""; tab = "File"; file = null; repo = name }
}

