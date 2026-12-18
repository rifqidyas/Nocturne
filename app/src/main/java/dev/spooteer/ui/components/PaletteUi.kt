package dev.spooteer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.data.local.AppSettings
import dev.spooteer.data.local.SavedPalette
import dev.spooteer.i18n.tr
import dev.spooteer.ui.screens.textEntry
import dev.spooteer.ui.theme.DarkSpColors
import dev.spooteer.ui.theme.LightSpColors
import dev.spooteer.ui.theme.MonoSpColors
import dev.spooteer.ui.theme.Oklch
import dev.spooteer.ui.theme.PaletteGroup
import dev.spooteer.ui.theme.PalettePreview
import dev.spooteer.ui.theme.Palettes
import dev.spooteer.ui.theme.Sp
import dev.spooteer.ui.theme.SpColors
import dev.spooteer.ui.theme.ThemeMode
import dev.spooteer.ui.theme.WheelColor
import dev.spooteer.ui.theme.dynamicColorsSupported
import dev.spooteer.ui.theme.mode
import dev.spooteer.ui.theme.paletteId
import dev.spooteer.ui.theme.swatch
import dev.spooteer.ui.theme.title
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** "Gelap · Biru Nocturne": what is chosen now, in one line. */
@Composable
fun appearanceSummary(settings: AppSettings): String =
    settings.mode.title() + if (settings.mode == ThemeMode.MONO) "" else " · " + Palettes.name(settings.paletteId, settings.savedPalettes)

// ---- Theme -------------------------------------------------------------------------------------

/** Four small screens to choose from: follow the device, light, dark, black and white. */
@Composable
fun ThemePicker(settings: AppSettings, onChange: ((AppSettings) -> AppSettings) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().widthIn(max = 520.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ThemeMode.entries.forEach { mode ->
            val selected = settings.mode == mode
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .selectable(selected, role = Role.RadioButton) { onChange { it.copy(themeMode = mode.name) } }.padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(0.82f).clip(RoundedCornerShape(12.dp))
                        .border(if (selected) 2.5.dp else 1.dp, if (selected) Sp.Accent else Sp.TextMuted.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                ) {
                    when (mode) {
                        ThemeMode.SYSTEM -> Row {
                            MiniScreen(LightSpColors, Modifier.weight(1f))
                            MiniScreen(DarkSpColors, Modifier.weight(1f))
                        }
                        ThemeMode.LIGHT -> MiniScreen(LightSpColors, Modifier.fillMaxWidth())
                        ThemeMode.DARK -> MiniScreen(DarkSpColors, Modifier.fillMaxWidth())
                        ThemeMode.MONO -> MiniScreen(MonoSpColors, Modifier.fillMaxWidth())
                    }
                }
                Text(
                    mode.title(), fontSize = 12.5.sp, lineHeight = 16.sp, textAlign = TextAlign.Center, maxLines = 2,
                    color = if (selected) Sp.Accent else Sp.Text, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/** The accent is left grey here: the theme doesn't choose the colour, the palette does. */
@Composable
private fun MiniScreen(c: SpColors, modifier: Modifier) {
    Column(modifier.fillMaxHeight().background(c.bg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth(0.6f).height(5.dp).clip(CircleShape).background(c.text))
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(6.dp)).background(c.cardHigh))
        Box(Modifier.fillMaxWidth(0.8f).height(4.dp).clip(CircleShape).background(c.textMuted))
        Box(Modifier.fillMaxWidth(0.5f).height(4.dp).clip(CircleShape).background(c.textMuted))
    }
}

// ---- Palette -----------------------------------------------------------------------------------

private fun AppSettings.withPalette(id: String): AppSettings =
    if (id == Palettes.WALLPAPER) copy(dynamicColor = true) else copy(dynamicColor = false, palette = id)

/**
 * "Palet warna" (ready-made, a few first and the rest behind "Semua palet") and "Warna sendiri"
 * (the wheel). Choosing a colour in Monokrom, which has none, goes to the dark theme.
 */
@Composable
fun PalettePicker(settings: AppSettings, onChange: ((AppSettings) -> AppSettings) -> Unit, modifier: Modifier = Modifier) {
    val mono = settings.mode == ThemeMode.MONO
    val current = settings.paletteId.takeIf { !mono }
    fun choose(id: String) = onChange { it.withPalette(id).copy(themeMode = if (mono) ThemeMode.DARK.name else it.themeMode) }
    var all by remember { mutableStateOf(false) }
    // A preview never outlives the page.
    DisposableEffect(Unit) { onDispose { PalettePreview.id = null } }

    Column(modifier.fillMaxWidth()) {
        if (mono) Text(
            tr("Monokrom tidak memakai palet. Paletmu tersimpan; memilih warna di bawah akan kembali ke tema gelap.",
                "Monochrome doesn't use a palette. Yours is kept; choosing a colour below goes back to the dark theme."),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp),
        )
        if (!all) {
            // A palette from the full list takes the last place, so the one in use is always in view.
            val other = Palettes.all.firstOrNull { it.id == current && it !in Palettes.popular }
            val shown = if (other == null) Palettes.popular else Palettes.popular.dropLast(1) + other
            Swatches {
                if (dynamicColorsSupported()) WallpaperSwatch(current == Palettes.WALLPAPER) { choose(Palettes.WALLPAPER) }
                shown.forEach { p -> Swatch(p.name, p.swatch, current == p.id) { choose(p.id) } }
            }
            TextButton(onClick = { all = true }) { Text(tr("Semua palet (${Palettes.all.size})", "All palettes (${Palettes.all.size})"), color = Sp.Accent) }
        } else {
            if (dynamicColorsSupported()) Swatches { WallpaperSwatch(current == Palettes.WALLPAPER) { choose(Palettes.WALLPAPER) } }
            PaletteGroup.entries.forEach { group ->
                Text(group.title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
                Swatches { Palettes.all.filter { it.group == group }.forEach { p -> Swatch(p.name, p.swatch, current == p.id) { choose(p.id) } } }
            }
            TextButton(onClick = { all = false }) { Text(tr("Tampilkan lebih sedikit", "Show fewer"), color = Sp.Accent) }
        }

        Text(tr("Warna sendiri", "Your own colour"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 18.dp))
        Text(
            tr("Geser titik di roda: arah untuk warna, jarak dari tengah untuk kepekatan. Gelap-terangnya diatur Nocturne supaya tulisan tetap terbaca.",
                "Drag the dot: the direction is the colour, the distance from the middle how strong it is. Nocturne sets how light it is, so text stays readable."),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp).widthIn(max = 560.dp),
        )
        OwnColor(settings, current, { choose(it) }, onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun WallpaperSwatch(selected: Boolean, onClick: () -> Unit) =
    Swatch(tr("Ikuti wallpaper", "From wallpaper"), null, selected, onClick)

/** [colors]: one or two; null: the wallpaper's. */
@Composable
private fun Swatch(name: String, colors: List<Color>?, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(12.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(50.dp).border(2.5.dp, if (selected) Sp.Text else Color.Transparent, CircleShape).padding(5.dp).clip(CircleShape)
                .then(
                    when {
                        colors == null -> Modifier.background(Sp.CardHigh)
                        colors.size == 2 -> Modifier.background(Brush.linearGradient(0.35f to colors[0], 0.65f to colors[1]))
                        else -> Modifier.background(colors[0])
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            // (The swatches are all light enough for a dark tick.)
            if (selected) Icon(Icons.Default.Check, null, tint = if (colors == null) Sp.Text else Color(0xFF14181E), modifier = Modifier.size(20.dp))
            else if (colors == null) Icon(Icons.Default.Palette, null, tint = Sp.TextDim, modifier = Modifier.size(20.dp))
        }
        Text(
            name, fontSize = 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (selected) Sp.Text else Sp.TextDim, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

// ---- The wheel ---------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnColor(settings: AppSettings, current: String?, choose: (String) -> Unit, onChange: ((AppSettings) -> AppSettings) -> Unit) {
    val chosen = current?.let(Palettes::wheelColors)
    // Starts at the palette in use, so the first touch changes it a little instead of jumping.
    val start = chosen ?: (Palettes.tone(settings.palette).swatch().map { c -> Oklch.of(c).let { (_, ch, h) -> WheelColor(h, ch.coerceAtMost(WheelColor.MAX_CHROMA)) } })
    // One state for as long as the page is open (the wheel's gestures hold on to it), set again when another palette is chosen.
    val state = remember { mutableStateOf(start) }
    remember(current) { state.value = start }
    var points by state
    val two = points.size == 2
    var naming by remember { mutableStateOf(false) }

    fun show(new: List<WheelColor>) { points = new; PalettePreview.id = Palettes.custom(new[0], new.getOrNull(1)) }
    fun keep(new: List<WheelColor> = points) {
        points = new
        choose(Palettes.custom(new[0], new.getOrNull(1)))
        PalettePreview.id = null
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice(tr("Satu warna", "One colour"), !two) { if (two) keep(points.take(1)) }
        Choice(tr("Dua warna", "Two colours"), two) { if (!two) keep(points + points[0].let { WheelColor((it.hue + 90f) % 360f, it.chroma.coerceAtLeast(0.1f)) }) }
    }
    Spacer(Modifier.height(14.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ColorWheel(points, onChange = { show(it) }, onDone = { keep() }, Modifier.size(248.dp))
        Column(Modifier.widthIn(min = 200.dp, max = 280.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            points.forEachIndexed { i, p ->
                ColorCode(if (two) tr("Warna ${i + 1}", "Colour ${i + 1}") else tr("Kode warna", "Colour code"), p) { new -> keep(points.toMutableList().also { it[i] = new }) }
            }
            val saved = settings.savedPalettes
            val inUse = saved.firstOrNull { it.id == current }
            when {
                inUse != null -> OutlinedButton(onClick = { onChange { s -> s.copy(savedPalettes = s.savedPalettes.filterNot { it.id == inUse.id }) } }) {
                    Text(tr("Hapus \"${inUse.name}\"", "Delete \"${inUse.name}\""), color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                chosen != null && saved.size < Palettes.MAX_SAVED -> Button(
                    onClick = { naming = true }, colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                ) { Text(tr("Simpan palet ini", "Save this palette")) }
                chosen != null -> Text(
                    tr("Sudah ada ${Palettes.MAX_SAVED} palet tersimpan. Hapus salah satu dulu untuk menyimpan yang baru.", "You already have ${Palettes.MAX_SAVED} saved palettes. Delete one to save another."),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    if (settings.savedPalettes.isNotEmpty()) {
        Text(tr("Palet tersimpan", "Saved palettes"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
        Swatches { settings.savedPalettes.forEach { p -> Swatch(p.name, Palettes.tone(p.id).swatch(), current == p.id) { choose(p.id) } } }
    }
    if (naming && chosen != null) NameDialog(tr("Paletku ", "My palette ") + (settings.savedPalettes.size + 1), onDismiss = { naming = false }) { name ->
        naming = false
        val id = current
        onChange { s -> s.copy(savedPalettes = (s.savedPalettes.filterNot { it.id == id } + SavedPalette(name, id)).takeLast(Palettes.MAX_SAVED)) }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) Sp.Accent else Sp.Card)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (selected) Sp.OnAccent else Sp.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

/** The code people know colours by. What is typed becomes the nearest place on the wheel. */
@Composable
private fun ColorCode(label: String, point: WheelColor, onColor: (WheelColor) -> Unit) {
    val code = Palettes.code(point.color)
    var text by remember(code) { mutableStateOf(code) }
    var wrong by remember(code) { mutableStateOf(false) }
    fun use() {
        val c = WheelColor.parse(text)
        if (c == null) wrong = true else { wrong = false; onColor(c) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            text, { text = it.take(9); wrong = false }, label = { Text(label) }, singleLine = true, isError = wrong,
            supportingText = if (wrong) ({ Text(tr("Contoh: #FF8800", "For example #FF8800")) }) else null,
            leadingIcon = { Box(Modifier.size(22.dp).clip(CircleShape).background(point.color)) },
            modifier = Modifier.width(172.dp).textEntry(),
        )
        if (text != code) TextButton(onClick = ::use) { Text(tr("Pakai", "Use"), color = Sp.Accent) }
    }
}

@Composable
private fun NameDialog(suggestion: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(suggestion) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Sp.CardHigh,
        title = { Text(tr("Simpan palet", "Save palette"), color = Sp.Text) },
        text = { OutlinedTextField(name, { name = it.take(20) }, label = { Text(tr("Nama", "Name")) }, singleLine = true, modifier = Modifier.textEntry()) },
        confirmButton = { TextButton(onClick = { onSave(name.trim().ifEmpty { suggestion }) }) { Text(tr("Simpan", "Save"), color = Sp.Accent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Batal", "Cancel"), color = Sp.TextDim) } },
    )
}

/**
 * Hue around, strength outwards, one or two points to drag. [onChange] while dragging,
 * [onDone] when let go. Arrow keys move the focused wheel's last touched point.
 */
@Composable
fun ColorWheel(points: List<WheelColor>, onChange: (List<WheelColor>) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val now by rememberUpdatedState(points)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    var active by remember { mutableIntStateOf(0) }
    val focus = remember { MutableInteractionSource() }
    val focused by focus.collectIsFocusedAsState()
    val requester = remember { FocusRequester() }
    val ring = Sp.Accent
    val label = tr("Roda warna", "Colour wheel")
    // 72 slices: the steps between them can't be seen.
    val slices = remember { (0..72).map { i -> Oklch.color(0.78f, WheelColor.MAX_CHROMA, i * 5f) } }
    val middle = remember { Oklch.color(0.78f, 0f, 0f) }

    fun set(i: Int, hue: Float, chroma: Float) {
        // Whole degrees and small steps: dragging redraws the app only when the colour really changes.
        val p = WheelColor(((hue % 360f) + 360f).toInt() % 360f, ((chroma.coerceIn(0f, WheelColor.MAX_CHROMA) * 200).toInt()) / 200f)
        if (now.getOrNull(i) != null && now[i] != p) change(now.toMutableList().also { it[i] = p })
    }

    Canvas(
        modifier.semantics { contentDescription = label }
            .onKeyEvent { e ->
                val (dh, dc) = when (e.key) {
                    Key.DirectionRight -> 4f to 0f
                    Key.DirectionLeft -> -4f to 0f
                    Key.DirectionUp -> 0f to 0.01f
                    Key.DirectionDown -> 0f to -0.01f
                    else -> return@onKeyEvent false
                }
                val i = active.coerceIn(now.indices)
                if (e.type == KeyEventType.KeyDown) set(i, now[i].hue + dh, now[i].chroma + dc + 0.001f) else done()
                true
            }
            .focusRequester(requester).focusable(interactionSource = focus)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = min(size.width, size.height) / 2f - EDGE.toPx()
                    if ((down.position - c).getDistance() > r + EDGE.toPx()) return@awaitEachGesture
                    // Taken at once: the page behind must not scroll along.
                    down.consume()
                    runCatching { requester.requestFocus() } // the arrow keys go on from here
                    active = now.indices.minBy { (place(now[it], c, r) - down.position).getDistance() }
                    fun move(p: Offset) {
                        val d = p - c
                        set(active, (atan2(d.y, d.x) * 180f / PI.toFloat()), (hypot(d.x, d.y) / r) * WheelColor.MAX_CHROMA)
                    }
                    move(down.position)
                    while (true) {
                        val event = awaitPointerEvent()
                        val p = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!p.pressed) { p.consume(); break }
                        move(p.position)
                        p.consume()
                    }
                    done()
                }
            },
    ) {
        val c = center
        val r = min(size.width, size.height) / 2f - EDGE.toPx()
        val disc = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c - Offset(r, r), Size(r * 2, r * 2))) }
        clipPath(disc) {
            drawCircle(Brush.sweepGradient(slices, c), r, c)
            drawCircle(Brush.radialGradient(listOf(middle, middle.copy(alpha = 0f)), c, r), r, c)
        }
        if (focused) drawCircle(ring, r + 5.dp.toPx(), c, style = Stroke(2.dp.toPx()))
        points.forEachIndexed { i, p ->
            val at = place(p, c, r)
            // Two rings, dark and white, so the point shows on every colour.
            drawCircle(Color(0xFF14181E), 17.dp.toPx(), at)
            drawCircle(Color.White, 15.5.dp.toPx(), at)
            drawCircle(p.color, 12.dp.toPx(), at)
            // The second point carries a small dot.
            if (i == 1) drawCircle(Color(0xFF14181E), 3.5.dp.toPx(), at)
        }
    }
}

private val EDGE = 18.dp

private fun place(p: WheelColor, center: Offset, radius: Float): Offset {
    val a = p.hue * PI.toFloat() / 180f
    val d = (p.chroma / WheelColor.MAX_CHROMA).coerceAtMost(1f) * radius
    return center + Offset(cos(a) * d, sin(a) * d)
}
