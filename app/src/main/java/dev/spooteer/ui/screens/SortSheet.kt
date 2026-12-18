package dev.spooteer.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Plays once each time the order changes: the songs settle into place (a quick fade and an
 * 8 dp rise), so the change is noticed without rows flying around.
 */
@Composable
fun rememberSortSettle(sort: TrackSort): Animatable<Float, AnimationVector1D> {
    val progress = remember { Animatable(1f) }
    val shown = remember { arrayOf(sort) }
    LaunchedEffect(sort) {
        if (shown[0] == sort) return@LaunchedEffect
        shown[0] = sort
        progress.snapTo(0f)
        progress.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
    }
    return progress
}

/** A song row's part of [rememberSortSettle] (read while drawing: no recomposition per frame). */
fun Modifier.sortSettle(progress: Animatable<Float, AnimationVector1D>): Modifier = graphicsLayer {
    val t = progress.value
    alpha = 0.3f + 0.7f * t
    translationY = (1f - t) * 8.dp.toPx()
}

/** Phone: the current order above the songs; tap to choose another. */
@Composable
fun SortBar(sort: TrackSort, isDefault: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = Dim.ScreenPad - 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        val tint by animateColorAsState(if (isDefault) Sp.TextDim else Sp.Accent, tween(200), label = "sortTint")
        Row(
            Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Filled.Sort, null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(sort.label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/**
 * Phone: Spotify-style "Urutkan berdasarkan" sheet. Tapping an option shows the choice for a
 * moment (highlight moves, arrow turns) and then closes; the chosen one again flips the direction.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SortSheet(choices: SortChoices, current: TrackSort, onPick: (TrackSort) -> Unit, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(current) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = Sp.CardHigh) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                tr("Urutkan berdasarkan", "Sort by"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text,
                modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
            )
            choices.options.forEach { option ->
                SortOptionRow(option, shown, onClick = {
                    val next = shown.pick(option)
                    shown = next
                    onPick(next)
                    scope.launch {
                        delay(220) // let the highlight / arrow finish before the sheet slides away
                        state.hide()
                        onDismiss()
                    }
                })
            }
        }
    }
}

@Composable
private fun SortOptionRow(option: SortBy, current: TrackSort, onClick: () -> Unit) {
    val selected = current.by == option
    val bg by animateColorAsState(if (selected) Sp.Accent.copy(alpha = 0.12f) else Color.Transparent, tween(180), label = "sortBg")
    val fg by animateColorAsState(if (selected) Sp.Accent else Sp.Text, tween(180), label = "sortFg")
    val turn by animateFloatAsState(if (selected && current.descending) 180f else 0f, tween(220, easing = FastOutSlowInEasing), label = "sortArrow")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 1.dp).clip(RoundedCornerShape(14.dp))
            .background(bg).clickable(onClick = onClick).padding(horizontal = 12.dp).height(50.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(option.title, color = fg, fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
            if (selected && option != SortBy.CUSTOM) Text(current.directionLabel(), color = Sp.TextDim, fontSize = 12.sp)
        }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedVisibility(selected && option != SortBy.CUSTOM, enter = fadeIn(tween(160)) + scaleIn(tween(160), 0.8f), exit = fadeOut(tween(120)) + scaleOut(tween(120), 0.8f)) {
                // Up = A–Z / oldest / shortest first.
                Icon(Icons.Default.ArrowUpward, current.directionLabel(), tint = Sp.Accent, modifier = Modifier.size(20.dp).rotate(turn))
            }
            androidx.compose.animation.AnimatedVisibility(selected && option == SortBy.CUSTOM, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(Sp.Accent))
            }
        }
    }
}
