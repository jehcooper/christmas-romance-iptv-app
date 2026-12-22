package app.sideline.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sideline.tv.ui.C
import app.sideline.tv.ui.GamecastView
import app.sideline.tv.ui.rememberGamecast



/** "OK  Skip intro" style prompt at the bottom right. */
@Composable
fun SkipPrompt(label: String) {
    Box(Modifier.fillMaxSize().padding(end = 56.dp, bottom = 120.dp), contentAlignment = Alignment.BottomEnd) {
        Row(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xEEFFFFFF)).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("OK", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.border(1.5.dp, Color.Black, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
            Spacer(Modifier.width(10.dp))
            Text(label, color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Next-episode countdown. */
@Composable
fun NextEpisodeCard(label: String, seconds: Int) {
    Box(Modifier.fillMaxSize().padding(end = 56.dp, bottom = 120.dp), contentAlignment = Alignment.BottomEnd) {
        Column(Modifier.width(440.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xEE101620))
            .border(2.dp, C.Accent, RoundedCornerShape(14.dp)).padding(18.dp)) {
            Text("NEXT EPISODE IN $seconds s", color = C.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Text(label, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            Text("OK: play now · Back: cancel", color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Shown once per kind of player: what each button does. */
@Composable
fun KeysCard(title: String, lines: List<Pair<String, String>>) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(620.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0101620)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            lines.forEach { (k, v) ->
                Row {
                    Text(k, color = C.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(170.dp))
                    Text(v, color = C.Text, fontSize = 15.sp)
                }
            }
            Text("Press any button to close. The same hints show at the bottom whenever the controls appear.",
                color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
