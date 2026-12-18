package dev.spooteer.ui.desktop

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.i18n.tr
import dev.spooteer.ui.screens.SortBy
import dev.spooteer.ui.screens.SortChoices
import dev.spooteer.ui.screens.TrackSort
import dev.spooteer.ui.screens.title
import dev.spooteer.ui.theme.Sp

/**
 * Next to "Cari di daftar ini": the current order; click for Spotify's "Urutkan berdasarkan"
 * menu. Picking the option already chosen turns its direction around.
 */
@Composable
fun SortButton(choices: SortChoices, sort: TrackSort, onPick: (TrackSort) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val isDefault = sort == choices.default
    val tint by animateColorAsState(if (isDefault) Dk.Dim else Sp.Accent, tween(180), label = "sortTint")
    Box(modifier) {
        Row(
            Modifier.height(40.dp).clip(RoundedCornerShape(13.dp)).background(Dk.Panel)
                .hoverBg(RoundedCornerShape(13.dp), selected = if (open) Dk.Selected else null)
                .clickable { open = true }.handCursor().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Like Spotify's "Custom order ≡": the order, then the list icon.
            Text(sort.label, color = if (isDefault) Sp.Text else Sp.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Icon(Icons.AutoMirrored.Filled.FormatListBulleted, tr("Urutkan", "Sort"), tint = tint, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false }, offset = DpOffset(0.dp, 6.dp),
            containerColor = if (Sp.isDark) Sp.shade(0xFF141B25) else Color.White, shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                tr("Urutkan berdasarkan", "Sort by"), color = Dk.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
            )
            choices.options.forEach { option ->
                SortMenuRow(option, sort) { open = false; onPick(sort.pick(option)) }
            }
        }
    }
}

@Composable
private fun SortMenuRow(option: SortBy, sort: TrackSort, onClick: () -> Unit) {
    val selected = sort.by == option
    Row(
        Modifier.widthIn(min = 236.dp).padding(horizontal = 6.dp).height(40.dp)
            .hoverBg(RoundedCornerShape(10.dp), selected = if (selected) Dk.Selected else null)
            .clickable(onClick = onClick).handCursor().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(option.title, color = if (selected) Sp.Accent else Sp.Text, fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (selected && option != SortBy.CUSTOM) Text(sort.directionLabel(), color = Dk.Muted, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            val turn by animateFloatAsState(if (sort.descending) 180f else 0f, tween(220, easing = FastOutSlowInEasing), label = "menuArrow")
            androidx.compose.animation.AnimatedVisibility(selected, enter = fadeIn(tween(140)) + scaleIn(tween(140), 0.8f), exit = fadeOut(tween(100)) + scaleOut(tween(100), 0.8f)) {
                if (option == SortBy.CUSTOM) Box(Modifier.size(7.dp).clip(CircleShape).background(Sp.Accent))
                else Icon(Icons.Default.ArrowUpward, null, tint = Sp.Accent, modifier = Modifier.size(16.dp).rotate(turn))
            }
        }
    }
}
