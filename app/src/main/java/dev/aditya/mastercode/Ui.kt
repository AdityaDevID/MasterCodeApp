// MasterCode by AdityaDevID - komponen bergaya web (mc-card, mc-btn, mc-chip)
package dev.aditya.mastercode

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Accent = Color(0xFF2F81F7)
val OnAccent = Color(0xFF0B0F14)
val accentBrush = Brush.linearGradient(listOf(Accent, Accent.copy(alpha = .75f)))
private val Pill = RoundedCornerShape(50)

@Composable
fun McButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, ghost: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val style = if (ghost) Modifier.background(Panel).border(1.dp, Line, Pill) else Modifier.background(accentBrush)
    Row(modifier.padding(vertical = 3.dp).alpha(if (enabled) 1f else .5f).clip(Pill).then(style)
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides if (ghost) Color(0xFFE5E7EB) else OnAccent) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) { content() }
        }
    }
}

@Composable
fun McInput(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, label: (@Composable () -> Unit)? = null,
            placeholder: (@Composable () -> Unit)? = null, leadingIcon: (@Composable () -> Unit)? = null,
            visualTransformation: VisualTransformation = VisualTransformation.None, singleLine: Boolean = false,
            shape: Shape = RoundedCornerShape(12.dp)) {
    val style = MaterialTheme.typography.bodyMedium.copy(color = Color(0xFFE6EDF3))
    BasicTextField(value, onValueChange, modifier.padding(vertical = 3.dp), textStyle = style, singleLine = singleLine,
        visualTransformation = visualTransformation, cursorBrush = SolidColor(Accent)) { field ->
        Row(Modifier.clip(shape).background(Panel).border(1.dp, Line, shape).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (leadingIcon != null) { leadingIcon(); Spacer(Modifier.width(8.dp)) }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) CompositionLocalProvider(LocalContentColor provides Muted) {
                    ProvideTextStyle(style.copy(color = Muted)) { (placeholder ?: label)?.invoke() }
                }
                field()
            }
        }
    }
}

@Composable
fun McChip(label: String, active: Boolean, onClick: () -> Unit) {
    val style = if (active) Modifier.background(accentBrush) else Modifier.background(Panel).border(1.dp, Line, Pill)
    Text(label, Modifier.clip(Pill).then(style).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        color = if (active) OnAccent else Color(0xFF9CA3AF), fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
}

// Ajakan follow: muncul tiap app dibuka sampai tombol Follow ditekan
@Composable
fun SupportDialog() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("mc_support", Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(!prefs.getBoolean("followed", false)) }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        confirmButton = {
            McButton({
                val ok = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/AdityaDevID"))) }.isSuccess
                if (ok) { prefs.edit().putBoolean("followed", true).apply(); show = false }
            }) { Text("Follow di GitHub") }
        },
        dismissButton = { McButton({ show = false }, ghost = true) { Text("Nanti aja") } },
        title = { Text("Dukung saya di GitHub ⭐") },
        text = { Text("MasterCode dibuat oleh AdityaDevID. Kalau aplikasinya membantu, follow github.com/AdityaDevID ya!") })
}
