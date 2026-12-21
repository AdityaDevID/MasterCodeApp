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
                surfaceVariant = Panel, onSurface = Color(0xFFE6EDF3), onSurfaceVariant = Muted, surfaceContainer = Panel, outline = Line, outlineVariant = Line, secondaryContainer = Color(0xFF1F3A63))) {
                val d = Typography()
                val f = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.sora))
                MaterialTheme(typography = d.copy(bodyLarge = d.bodyLarge.copy(fontFamily = f), bodyMedium = d.bodyMedium.copy(fontFamily = f),
                    bodySmall = d.bodySmall.copy(fontFamily = f), titleLarge = d.titleLarge.copy(fontFamily = f), labelLarge = d.labelLarge.copy(fontFamily = f),
                    labelMedium = d.labelMedium.copy(fontFamily = f), headlineLarge = d.headlineLarge.copy(fontFamily = f))) {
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
    val editing = s.repo.isNotEmpty() && nav != "Terminal"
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
            if (!editing) Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(40.dp).clip(CircleShape))
                Text("  MasterCode", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
            if (!editing) NavigationBar(containerColor = Panel) {
                listOf("Dashboard" to "⌂", "Jelajah" to "⌕", "Terminal" to ">_").forEach { (n, icon) ->
                    NavigationBarItem(nav == n, {
                        // jangan buang editan yang belum di-commit
                        if (n != "Terminal") { s.repo = ""; s.file = null }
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
    val docs = mutableStateListOf<Doc>()
    var tab by mutableStateOf("File")
    var branch by mutableStateOf("")
    fun open(name: String) { path = ""; branch = ""; tab = "File"; file = null; repo = name }
}

