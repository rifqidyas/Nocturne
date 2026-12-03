package dev.spooteer.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp
import kotlin.math.roundToInt

/** "Crossfade": 0 (off) to 10 seconds, in whole seconds. Saved when the slider is let go. */
@Composable
fun CrossfadeSetting(seconds: Int, onChange: (Int) -> Unit) {
    var value by remember(seconds) { mutableFloatStateOf(seconds.toFloat()) }
    val shown = value.roundToInt()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Crossfade", color = Sp.Text)
                Text(
                    tr("Lagu berikutnya mulai sambil lagu ini memudar", "The next song fades in as this one fades out"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                if (shown == 0) tr("Mati", "Off") else tr("$shown detik", "$shown s"),
                color = if (shown == 0) Sp.TextDim else Sp.Accent, style = MaterialTheme.typography.labelLarge,
            )
        }
        Slider(
            value = value, onValueChange = { value = it }, valueRange = 0f..10f, steps = 9,
            onValueChangeFinished = { onChange(value.roundToInt()) },
            colors = SliderDefaults.colors(thumbColor = Sp.Accent, activeTrackColor = Sp.Accent),
        )
    }
}
