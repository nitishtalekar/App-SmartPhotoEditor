package com.smartphotoeditor.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.CurveChannel
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.grade.Grade
import com.smartphotoeditor.model.grade.GradeCatalog
import com.smartphotoeditor.model.grade.GradeStyle
import com.smartphotoeditor.model.grade.ToneRange
import com.smartphotoeditor.ui.AppSlider
import com.smartphotoeditor.ui.Choice
import com.smartphotoeditor.ui.Space
import kotlin.math.roundToInt

private enum class Shelf(val label: String) { SUGGESTED("Suggested"), ALL("All looks"), MINE("My presets"), ADJUST("Adjust") }

private enum class GradeSection(val label: String) { WHEELS("Wheels"), TONE("Tone"), COLOR("Color"), HSL("HSL"), FINISH("Finish") }

/** The creative layer: looks rendered from this photo, and the controls behind each one. */
@Composable
fun GradePanel(
    state: GradeUiState,
    edit: EditState,
    grading: GradeController,
    curveHeight: Dp,
    modifier: Modifier = Modifier,
) {
    var chosen by rememberSaveable { mutableStateOf(Shelf.SUGGESTED) }
    val grade = edit.grade
    // There is nothing to adjust without a look.
    val shelf = if (grade == null && chosen == Shelf.ADJUST) Shelf.SUGGESTED else chosen
    Column(modifier.fillMaxWidth()) {
        Layers(edit, grading)
        Strip {
            Shelf.entries.filter { it != Shelf.ADJUST || grade != null }.forEach { item ->
                Choice(item.label, item == shelf, { chosen = item })
            }
        }
        if (state.error != null) {
            Text(state.error, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.error)
            TextButton(grading::refresh, Modifier.padding(horizontal = Space.s)) { Text("Try again") }
        }
        if (grade != null && grade.adaptive && state.adaptation != null && !state.working &&
            grade.adaptation != state.adaptation
        ) {
            Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Muted("The photo changed since this look was fitted to it.", Modifier.weight(1f))
                TextButton(grading::readapt) { Text("Refit") }
            }
        }
        if (grade == null || shelf != Shelf.ADJUST) {
            Looks(shelf, state, grade, grading, onCustomize = { chosen = Shelf.ADJUST })
        } else {
            Adjust(state, grade, grading, curveHeight)
        }
    }
}

/** Corrections and grade are independent layers, rendered in that order. */
@Composable
private fun Layers(edit: EditState, grading: GradeController) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.s)) {
        LayerSwitch("Corrections", edit.correctionsEnabled, true, grading::setCorrectionsEnabled, Modifier.weight(1f))
        LayerSwitch("Grade", edit.activeGrade != null, edit.grade != null, grading::setGradeEnabled, Modifier.weight(1f))
    }
}

@Composable
private fun LayerSwitch(label: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier) {
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .toggleable(on, enabled, Role.Switch, onChange)
            .padding(horizontal = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Switch(on, null, enabled = enabled)
    }
}

@Composable
private fun Looks(
    shelf: Shelf,
    state: GradeUiState,
    grade: Grade?,
    grading: GradeController,
    onCustomize: () -> Unit,
) {
    if (state.working) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = Space.m, vertical = Space.xs))
        Muted("Rendering looks from your photo: ${state.thumbnails.size} of ${state.styles.size}", Modifier.padding(horizontal = Space.m))
    }
    // With every look on screen, the chosen one's controls stay above the grid.
    if (shelf == Shelf.ALL) Chosen(state, grade, grading, onCustomize)

    val styles = when (shelf) {
        Shelf.SUGGESTED -> state.suggestions.mapNotNull { state.style(it.styleId) }
        Shelf.ALL -> GradeCatalog.styles
        Shelf.MINE -> state.presets
        Shelf.ADJUST -> emptyList()
    }
    // The look in use stays in view even when it is not on this shelf.
    val inUse = grade?.style?.id?.takeIf { shelf == Shelf.SUGGESTED }
        ?.let { id -> state.style(id)?.takeIf { style -> styles.none { it.id == style.id } } }
    val tiles: List<GradeStyle?> = listOf(null) + listOfNotNull(inUse) + styles

    @Composable
    fun tile(style: GradeStyle?, modifier: Modifier) {
        if (style == null) {
            LookTile("None", state.baseThumbnail, grade == null, modifier, onClick = grading::clear)
        } else {
            LookTile(
                style.name, state.thumbnails[style.id], grade?.style?.id == style.id, modifier,
                onHold = { grading.peek(style) }, onRelease = grading::endPeek,
                holding = state.peek?.grade?.style?.id == style.id,
            ) { grading.select(style) }
        }
    }

    if (shelf == Shelf.ALL) {
        tiles.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                row.forEach { tile(it, Modifier.weight(1f)) }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.s),
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            tiles.forEach { tile(it, Modifier.width(84.dp)) }
        }
        if (shelf == Shelf.MINE && state.presets.isEmpty()) {
            Muted("Customize a look, then save it here.", Modifier.padding(horizontal = Space.m, vertical = Space.s))
        }
        Chosen(state, grade, grading, onCustomize)
    }
}

/** Name, strength and comparison tools for the look in use. */
@Composable
private fun Chosen(state: GradeUiState, grade: Grade?, grading: GradeController, onCustomize: () -> Unit) {
    if (grade == null) {
        Muted(
            "Tap a look to apply it. Touch and hold to preview it. Suggestions are fits, not a ranking.",
            Modifier.padding(horizontal = Space.m, vertical = Space.s),
        )
        return
    }
    val saved = state.style(grade.style.id)
    val edited = saved != null && saved != grade.style
    Column(Modifier.padding(horizontal = Space.m).padding(top = Space.s)) {
        Text(grade.style.name + if (edited) " (edited)" else "", style = MaterialTheme.typography.titleMedium)
        Muted(grade.style.description)
        state.suggestions.find { it.styleId == grade.style.id }?.let { Muted("Suggested: ${it.reason.lowercase()}.") }
        IntensitySlider(grade, grading)
    }
    Strip {
        HoldButton("Hold: ungraded", grading::peekUngraded, grading::endPeek)
        if (state.pinned == null) TextButton(grading::pin) { Text("Pin to compare") }
        else TextButton(grading::unpin) { Text("Stop comparing") }
        TextButton(onCustomize) { Text("Customize") }
        if (state.presets.any { it.id == grade.style.id }) {
            TextButton({ grading.deletePreset(grade.style.id) }) { Text("Delete preset") }
        }
    }
    if (state.pinned != null) {
        Muted(
            "Pinned on the left of the divider. Choose another look to compare.",
            Modifier.padding(horizontal = Space.m).padding(bottom = Space.s),
        )
    }
}

@Composable
private fun IntensitySlider(grade: Grade, grading: GradeController) {
    Labeled(
        "Intensity", grade.intensity * 100f, 0f..Grade.MAX_INTENSITY * 100f, "${(grade.intensity * 100).roundToInt()}%",
        onChange = { v -> grading.change { it.copy(intensity = (v / 5f).roundToInt() * 5 / 100f) } },
        onFinished = grading::commit,
    )
}

@Composable
private fun Adjust(state: GradeUiState, grade: Grade, grading: GradeController, curveHeight: Dp) {
    var section by rememberSaveable { mutableStateOf(GradeSection.WHEELS) }
    var naming by rememberSaveable { mutableStateOf(false) }
    val style = grade.style
    val saved = state.style(style.id)

    Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
        Text(style.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton(grading::revert, enabled = saved != null && saved != style) { Text("Revert") }
        TextButton({ naming = true }) { Text("Save preset") }
    }
    Strip {
        GradeSection.entries.forEach { item -> Choice(item.label, item == section, { section = item }) }
    }
    when (section) {
        GradeSection.WHEELS -> Wheels(grade, grading)
        GradeSection.TONE -> Tone(style, grading, curveHeight)
        GradeSection.COLOR -> Colour(style, grading)
        GradeSection.HSL -> Selective(style, grading)
        GradeSection.FINISH -> Finish(style, grading)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(grade.adaptive, role = Role.Switch) { on -> grading.change { it.copy(adaptive = on) }; grading.commit() }
            .padding(horizontal = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Fit to this photo", style = MaterialTheme.typography.labelLarge)
            Muted("Holds back what the photo already has and protects detail and skin tones")
        }
        Switch(grade.adaptive, null)
    }

    if (naming) {
        SavePresetDialog(
            suggestion = "${style.name} mine".take(24),
            onDismiss = { naming = false },
            onSave = { naming = false; grading.savePreset(it) },
        )
    }
}

@Composable
private fun SavePresetDialog(suggestion: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(suggestion) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save preset") },
        text = { OutlinedTextField(name, { name = it.take(24) }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton({ onSave(name) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Wheels(grade: Grade, grading: GradeController) {
    var range by rememberSaveable { mutableStateOf(ToneRange.SHADOWS) }
    val style = grade.style
    val wheel = style.wheel(range)
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        ToneRange.entries.forEach { item ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                ColorWheel(
                    item.label, style.wheel(item), item == range,
                    onSelect = { range = item },
                    onChange = { w -> grading.changeStyle { it.withWheel(item, w) } },
                    onFinished = grading::commit,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    item.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (item == range) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Column(Modifier.padding(horizontal = Space.m)) {
        StyleSlider("Hue", wheel.hue, 0f..360f, grading, "${wheel.hue.roundToInt()}°") { s, v ->
            s.withWheel(range, s.wheel(range).copy(hue = v))
        }
        StyleSlider("Strength", wheel.amount, 0f..100f, grading) { s, v ->
            s.withWheel(range, s.wheel(range).copy(amount = v))
        }
        StyleSlider("Brightness", wheel.luminance, -100f..100f, grading) { s, v ->
            s.withWheel(range, s.wheel(range).copy(luminance = v))
        }
        StyleSlider("Balance", style.balance, -100f..100f, grading) { s, v -> s.copy(balance = v) }
        IntensitySlider(grade, grading)
    }
}

private val GradeChannels =
    listOf(CurveChannel.LUMINANCE, CurveChannel.RED, CurveChannel.GREEN, CurveChannel.BLUE)

@Composable
private fun Tone(style: GradeStyle, grading: GradeController, curveHeight: Dp) {
    var channel by rememberSaveable { mutableStateOf(CurveChannel.LUMINANCE) }
    val curve = when (channel) {
        CurveChannel.RED -> style.red
        CurveChannel.GREEN -> style.green
        CurveChannel.BLUE -> style.blue
        else -> style.curve
    }
    Strip {
        GradeChannels.forEach { item -> Choice(item.label, item == channel, { channel = item }) }
    }
    CurveEditor(
        channel, curve,
        onChange = { next ->
            grading.changeStyle {
                when (channel) {
                    CurveChannel.RED -> it.copy(red = next)
                    CurveChannel.GREEN -> it.copy(green = next)
                    CurveChannel.BLUE -> it.copy(blue = next)
                    else -> it.copy(curve = next)
                }
            }
        },
        onFinished = grading::commit,
        modifier = Modifier.fillMaxWidth().height(curveHeight).padding(horizontal = Space.m),
    )
}

@Composable
private fun Colour(style: GradeStyle, grading: GradeController) {
    Column(Modifier.padding(horizontal = Space.m)) {
        StyleSlider("Warmth", style.warmth, -100f..100f, grading) { s, v -> s.copy(warmth = v) }
        StyleSlider("Tint", style.tint, -100f..100f, grading) { s, v -> s.copy(tint = v) }
        StyleSlider("Saturation", style.saturation, -100f..100f, grading) { s, v -> s.copy(saturation = v) }
        StyleSlider("Vibrance", style.vibrance, -100f..100f, grading) { s, v -> s.copy(vibrance = v) }
        StyleSlider("Shadow color", style.shadowSaturation, -100f..100f, grading) { s, v -> s.copy(shadowSaturation = v) }
        StyleSlider("Highlight color", style.highlightSaturation, -100f..100f, grading) { s, v ->
            s.copy(highlightSaturation = v)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(style.monochrome, role = Role.Switch) { on ->
                grading.changeStyle { it.copy(monochrome = on) }
                grading.commit()
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Black and white", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Switch(style.monochrome, null)
        }
        if (style.monochrome) {
            val mixer = style.mixer
            StyleSlider("Red mix", mixer.red, -50f..150f, grading) { s, v -> s.copy(mixer = s.mixer.copy(red = v)) }
            StyleSlider("Green mix", mixer.green, -50f..150f, grading) { s, v -> s.copy(mixer = s.mixer.copy(green = v)) }
            StyleSlider("Blue mix", mixer.blue, -50f..150f, grading) { s, v -> s.copy(mixer = s.mixer.copy(blue = v)) }
        }
    }
}

@Composable
private fun Selective(style: GradeStyle, grading: GradeController) {
    var band by rememberSaveable { mutableStateOf(HslBand.ORANGE) }
    val shift = style.hsl(band)
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.s)) {
        HslBand.entries.forEach { item ->
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .selectable(item == band, role = Role.RadioButton) { band = item }
                    .semantics { contentDescription = item.label + if (item in style.hsl) ", changed" else "" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(if (item == band) 32.dp else 24.dp)
                        .then(
                            if (item == band) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, MaterialTheme.shapes.extraLarge)
                            else Modifier,
                        )
                        .padding(if (item == band) 4.dp else 0.dp)
                        .clip(MaterialTheme.shapes.extraLarge)
                        .background(Color.hsl(item.centerHue, 0.65f, 0.52f)),
                )
                if (item in style.hsl) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).size(4.dp)
                            .clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
    fun update(block: (HslShift) -> HslShift): (GradeStyle) -> GradeStyle = { it.withHsl(band, block(it.hsl(band))) }
    Column(Modifier.padding(horizontal = Space.m)) {
        StyleSlider("${band.label} hue", shift.hue, -100f..100f, grading) { s, v -> update { it.copy(hue = v) }(s) }
        StyleSlider("Saturation", shift.saturation, -100f..100f, grading) { s, v -> update { it.copy(saturation = v) }(s) }
        StyleSlider("Luminance", shift.luminance, -100f..100f, grading) { s, v -> update { it.copy(luminance = v) }(s) }
    }
}

@Composable
private fun Finish(style: GradeStyle, grading: GradeController) {
    Column(Modifier.padding(horizontal = Space.m)) {
        StyleSlider("Black point", style.blacks, -100f..100f, grading) { s, v -> s.copy(blacks = v) }
        StyleSlider("Highlight roll-off", style.rolloff, 0f..100f, grading) { s, v -> s.copy(rolloff = v) }
        StyleSlider("Film grain", style.grain, 0f..100f, grading) { s, v -> s.copy(grain = v) }
        StyleSlider("Vignette", style.vignette, -100f..100f, grading) { s, v -> s.copy(vignette = v) }
    }
}

@Composable
private fun StyleSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    grading: GradeController,
    text: String = value.roundToInt().toString(),
    set: (GradeStyle, Float) -> GradeStyle,
) {
    val apply by rememberUpdatedState(set)
    Labeled(
        label, value, range, text,
        onChange = { v -> grading.changeStyle { apply(it, v.roundToInt().toFloat()) } },
        onFinished = grading::commit,
    )
}

@Composable
private fun Labeled(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: String,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(96.dp), style = MaterialTheme.typography.labelMedium)
        AppSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
        )
        Text(text, Modifier.width(44.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
    }
}

@Composable
private fun LookTile(
    label: String,
    thumbnail: Bitmap?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onHold: (() -> Unit)? = null,
    onRelease: () -> Unit = {},
    holding: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val click by rememberUpdatedState(onClick)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        tryAwaitRelease()
                        release()
                    },
                    onLongPress = { hold?.invoke() },
                    onTap = { click() },
                )
            }
            .semantics(mergeDescendants = true) {
                this.selected = selected
                onClick("Apply $label") { click(); true }
                if (onHold != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(if (holding) "Stop preview" else "Preview") {
                            if (holding) release() else hold?.invoke()
                            true
                        },
                    )
                }
            }
            .padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .border(2.dp, if (selected) colors.primary else Color.Transparent, MaterialTheme.shapes.medium)
                .padding(3.dp)
                .clip(MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail == null) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            else {
                val image = remember(thumbnail) { thumbnail.asImageBitmap() }
                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HoldButton(label: String, onDown: () -> Unit, onUp: () -> Unit) {
    var held by remember { mutableStateOf(false) }
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    DisposableEffect(Unit) { onDispose { up() } }
    fun set(value: Boolean) {
        held = value
        if (value) down() else up()
    }
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    set(true)
                    tryAwaitRelease()
                    set(false)
                })
            }
            .semantics(mergeDescendants = true) { onClick("Toggle preview") { set(!held); true } }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Strip(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
