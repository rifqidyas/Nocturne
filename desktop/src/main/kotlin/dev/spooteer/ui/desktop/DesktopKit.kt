package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.ui.components.TrackMenuAction
import dev.spooteer.ui.theme.LocalSpColors
import dev.spooteer.ui.theme.Sp

/**
 * Colours of the Windows layout, on top of the app theme ([Sp]) so light mode still works.
 * The window is one sheet of lightly tinted glass over a faint blue glow; panels on it are soft
 * washes. Kept low so the album covers stay the strongest colour.
 */
object Dk {
    /** The sheet that holds the whole app, over the glow. */
    val Glass: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0xCC0C121C) else Sp.shade(0xD9F7FBFF)
    /** Thin lines between the sheet's columns and around it. */
    val Edge: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0x1AA0E9FF) else Sp.shade(0x1A0D1B2E)
    val Window: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0xFF0A1220) else Sp.Bg
    val Panel: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0x12FFFFFF) else Sp.shade(0xB3EAF3FC)
    val Soft: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0x1CFFFFFF) else Sp.shade(0xFFDDEBF8)
    val Hover: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0x12FFFFFF) else Sp.shade(0xFFE3EEF9)
    val Line: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0x1AFFFFFF) else Sp.Divider
    val Selected: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Sp.shade(0x262196F3) else Sp.shade(0xFFD7E8F8)
    val Muted: Color @Composable @ReadOnlyComposable get() = Sp.TextMuted
    val Dim: Color @Composable @ReadOnlyComposable get() = Sp.TextDim
    val Danger: Color @Composable @ReadOnlyComposable get() = if (Sp.isDark) Color(0xFFFF9B8F) else Color(0xFFC62828)

    /** Main buttons: a soft gradient (two close shades, not a rainbow), dark text. */
    val Primary: Brush @Composable @ReadOnlyComposable get() = Brush.horizontalGradient(LocalSpColors.current.primary)
    val OnPrimary: Color @Composable @ReadOnlyComposable get() = LocalSpColors.current.onPrimary
}

/** Inter (SIL Open Font License, bundled in resources/font) for all text on Windows. */
val InterFont: FontFamily = FontFamily(
    Font("font/Inter-Regular.ttf", FontWeight.Normal),
    Font("font/Inter-Medium.ttf", FontWeight.Medium),
    Font("font/Inter-SemiBold.ttf", FontWeight.SemiBold),
    // Nocturne tops out at SemiBold: anything heavier asked for (e.g. by a Material default) gets it too.
    Font("font/Inter-SemiBold.ttf", FontWeight.Bold),
    Font("font/Inter-SemiBold.ttf", FontWeight.ExtraBold),
    Font("font/Inter-SemiBold.ttf", FontWeight.Black),
)

/** Headings: Inter SemiBold, slightly tighter at display sizes only. */
fun display(size: TextUnit) = TextStyle(fontFamily = InterFont, fontWeight = FontWeight.SemiBold, fontSize = size, letterSpacing = (-0.4).sp)

/** The theme's text styles in Inter, so every Text and Material component uses it. */
fun androidx.compose.material3.Typography.inInter(): androidx.compose.material3.Typography = androidx.compose.material3.Typography(
    displayLarge = displayLarge.copy(fontFamily = InterFont), displayMedium = displayMedium.copy(fontFamily = InterFont),
    displaySmall = displaySmall.copy(fontFamily = InterFont), headlineLarge = headlineLarge.copy(fontFamily = InterFont),
    headlineMedium = headlineMedium.copy(fontFamily = InterFont), headlineSmall = headlineSmall.copy(fontFamily = InterFont),
    titleLarge = titleLarge.copy(fontFamily = InterFont), titleMedium = titleMedium.copy(fontFamily = InterFont),
    titleSmall = titleSmall.copy(fontFamily = InterFont), bodyLarge = bodyLarge.copy(fontFamily = InterFont),
    bodyMedium = bodyMedium.copy(fontFamily = InterFont), bodySmall = bodySmall.copy(fontFamily = InterFont),
    labelLarge = labelLarge.copy(fontFamily = InterFont), labelMedium = labelMedium.copy(fontFamily = InterFont),
    labelSmall = labelSmall.copy(fontFamily = InterFont),
)

/** Background while the mouse is over it (or when selected), fading in and out quickly. */
fun Modifier.hoverBg(shape: Shape, color: Color? = null, selected: Color? = null): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val target = selected ?: if (hovered) (color ?: Dk.Hover) else (color ?: Dk.Hover).copy(alpha = 0f)
    val bg by androidx.compose.animation.animateColorAsState(target, androidx.compose.animation.core.tween(140), label = "hover")
    this.clip(shape).hoverable(source).background(bg)
}

fun Modifier.handCursor(): Modifier = pointerHoverIcon(PointerIcon.Hand)

/** Right click anywhere on the element. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.onRightClick(action: () -> Unit): Modifier =
    onPointerEvent(PointerEventType.Press) { if (it.buttons.isSecondaryPressed) action() }

enum class BtnKind { PRIMARY, SOFT, LINE, DANGER }

@Composable
fun DkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    kind: BtnKind = BtnKind.SOFT,
    enabled: Boolean = true,
    height: Dp = 40.dp,
) {
    val shape = RoundedCornerShape(13.dp)
    val bg = when (kind) {
        BtnKind.PRIMARY -> Modifier.background(Dk.Primary)
        BtnKind.SOFT, BtnKind.DANGER -> Modifier.background(Dk.Soft)
        BtnKind.LINE -> Modifier.background(Color.Transparent)
    }
    val fg = when (kind) {
        BtnKind.PRIMARY -> Dk.OnPrimary
        BtnKind.DANGER -> Dk.Danger
        else -> Sp.Text
    }
    Row(
        modifier.height(height).clip(shape).then(bg)
            .then(if (kind == BtnKind.LINE) Modifier.background(Color.Transparent).hoverBg(shape) else Modifier)
            .then(if (enabled) Modifier.clickable(onClick = onClick).handCursor() else Modifier.alpha(0.5f))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
fun DkIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Dk.Dim,
    size: Dp = 36.dp,
    iconSize: Dp = 20.dp,
    selected: Boolean = false,
) {
    Box(
        modifier.size(size).hoverBg(RoundedCornerShape(10.dp), selected = if (selected) Dk.Selected else null)
            .clickable(onClick = onClick).handCursor(),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = tint, modifier = Modifier.size(iconSize)) }
}

@Composable
fun PageTitle(title: String, subtitle: String? = null, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(title, style = display(38.sp), color = Sp.Text)
            if (subtitle != null) Text(subtitle, color = Dk.Dim, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { trailing() }
    }
}

@Composable
fun SectionHead(title: String, modifier: Modifier = Modifier, subtitle: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(title, style = display(22.sp), color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Dk.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        }
        if (action != null) Text(
            action, color = Dk.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).handCursor().padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** A track's actions as a menu: opened by right click or the ⋯ button. */
@Composable
fun TrackMenu(expanded: Boolean, actions: List<TrackMenuAction>, onDismiss: () -> Unit) {
    DropdownMenu(
        expanded = expanded, onDismissRequest = onDismiss,
        containerColor = if (Sp.isDark) Sp.shade(0xFF141B25) else Color.White, shape = RoundedCornerShape(14.dp),
    ) {
        actions.forEach { a ->
            val danger = a.label.startsWith("Hapus") || a.label.startsWith("Remove")
            DropdownMenuItem(
                text = { Text(a.label, color = if (danger) Dk.Danger else Sp.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) },
                onClick = { onDismiss(); a.onClick() },
                modifier = Modifier.height(38.dp),
            )
        }
    }
}

@Composable
fun MoreButton(actions: List<TrackMenuAction>) {
    var open by remember { mutableStateOf(false) }
    Box {
        DkIconButton(Icons.Default.MoreHoriz, dev.spooteer.i18n.tr("Opsi lainnya", "More options"), { open = true }, size = 32.dp, iconSize = 18.dp)
        TrackMenu(open, actions) { open = false }
    }
}

/** Plain thin slider (volume): a 4 dp line and a small dot, click or drag to set. */
@Composable
fun ThinSlider(value: Float, onChange: (Float) -> Unit, active: Color, inactive: Color, modifier: Modifier = Modifier) {
    val latest = androidx.compose.runtime.rememberUpdatedState(onChange)
    Box(
        modifier.height(24.dp).handCursor()
            .pointerInput(Unit) {
                detectTapGestures { o -> latest.value((o.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    latest.value((change.position.x / size.width).coerceIn(0f, 1f))
                }
            }
            .drawBehind {
                val h = 4.dp.toPx()
                val y = size.height / 2
                val r = CornerRadius(h / 2, h / 2)
                drawRoundRect(inactive, Offset(0f, y - h / 2), Size(size.width, h), r)
                drawRoundRect(active, Offset(0f, y - h / 2), Size(size.width * value.coerceIn(0f, 1f), h), r)
                drawCircle(active, 6.dp.toPx(), Offset(size.width * value.coerceIn(0f, 1f), y))
            },
    )
}

/** Thin progress line (downloads, offline share, matching). */
@Composable
fun ThinBar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp, track: Color = Dk.Soft) {
    Box(modifier.height(height).clip(RoundedCornerShape(height / 2)).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).clip(RoundedCornerShape(height / 2)).background(Dk.Primary))
    }
}
