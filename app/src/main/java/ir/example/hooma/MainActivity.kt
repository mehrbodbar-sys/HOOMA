package ir.example.hooma

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dagger.hilt.android.AndroidEntryPoint
import ir.example.hooma.ui.HoomaTheme
import ir.example.hooma.ui.editor.EditorRoute
import kotlinx.coroutines.delay

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HoomaTheme {
                var splash by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) { delay(950); splash = false }
                if (splash) HooomaSplash() else EditorRoute()
            }
        }
    }
}

@Composable
private fun HooomaSplash() {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val scale by animateFloatAsState(if (visible) 1f else .78f, tween(650, easing = FastOutSlowInEasing), label = "logo-scale")
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(550), label = "logo-alpha")
    Box(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF142D3B), Color(0xFF315D70), Color(0xFF547B80)))),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.scale(scale).alpha(alpha)) {
            Box(Modifier.size(92.dp).background(Color.White.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) {
                Text("H", color = Color.White, fontSize = 54.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.height(18.dp))
            Text("HOOMA", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 5.sp)
            Spacer(Modifier.height(7.dp))
            Text("SMART HOME DESIGNER", color = Color.White.copy(alpha = .78f), fontSize = 10.sp, letterSpacing = 2.4.sp)
        }
        Text("طراحی خانه، از ایده تا فضا", modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 54.dp), color = Color.White.copy(alpha = .82f), style = MaterialTheme.typography.bodyMedium)
    }
}
