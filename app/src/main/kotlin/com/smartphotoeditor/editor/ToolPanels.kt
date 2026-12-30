package com.smartphotoeditor.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.AdjustmentCategory
import com.smartphotoeditor.model.AspectPreset
import com.smartphotoeditor.model.CurveChannel
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.Geometry
import com.smartphotoeditor.model.HslBand
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.PixelSize
import com.smartphotoeditor.model.ToneCurve
import com.smartphotoeditor.ui.AppIconButton
import com.smartphotoeditor.ui.AppIcons
import com.smartphotoeditor.ui.Choice
import com.smartphotoeditor.ui.Space
import java.util.Locale

fun Adjustment.format(value: Float): String = when {
    this == Adjustment.EXPOSURE -> if (value == 0f) "0.00" else String.format(Locale.US, "%+.2f", value)
    min < 0f && value > 0f -> "+${value.toInt()}"
    else -> value.toInt().toString()
}

private fun signed(value: Float) = if (value > 0f) "+${value.toInt()}" else value.toInt().toString()

/** Name, current value and a reset for the active control, plus a reset for its whole group. */
@Composable
private fun PanelHeader(
    title: String,
    value: String,
    changed: Boolean,
    onReset: () -> Unit,
    groupLabel: String,
    groupChanged: Boolean,
    onResetGroup: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(48.dp).padding(start = Space.m, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            value,
            Modifier.padding(start = Space.s),
            style = MaterialTheme.typography.titleMedium,
            color = if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AppIconButton(AppIcons.Reset, "Reset $title", onReset, enabled = changed)
        Spacer(Modifier.weight(1f))
        TextButton(onResetGroup, enabled = groupChanged) { Text("Reset $groupLabel") }
    }
}

@Composable
private fun Strip(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun AdjustmentPanel(category: AdjustmentCategory, edit: EditState, model: EditorViewModel) {
    val items = Adjustment.entries.filter { it.category == category }
    var selected by rememberSaveable(category) { mutableStateOf(items.first()) }
    val value = edit[selected]
    val name = category.name.lowercase().replaceFirstChar { it.uppercase() }
    Column {
        PanelHeader(
            selected.label, selected.format(value), value != selected.neutral,
            onReset = { model.apply { it.reset(selected) } },
            groupLabel = name,
            groupChanged = items.any { edit[it] != it.neutral },
            onResetGroup = { model.apply { it.reset(category) } },
        )
        // Keyed so a drag on one control never carries over to the next.
        key(selected) {
            RulerDial(
                selected.label, value, selected.min..selected.max, selected.step, selected.format(value),
                onChange = { v -> model.preview { it.with(selected, v) } },
                onFinished = model::commit,
            )
        }
        Strip(Modifier.padding(top = Space.s)) {
            items.forEach { item ->
                Choice(item.label, item == selected, { selected = item }, changed = edit[item] != item.neutral)
            }
        }
    }
}

private enum class HslChannel(val label: String) { HUE("Hue"), SATURATION("Saturation"), LUMINANCE("Luminance") }

private fun HslShift.get(channel: HslChannel) = when (channel) {
    HslChannel.HUE -> hue
    HslChannel.SATURATION -> saturation
    HslChannel.LUMINANCE -> luminance
}

private fun HslShift.with(channel: HslChannel, v: Float) = when (channel) {
    HslChannel.HUE -> copy(hue = v)
    HslChannel.SATURATION -> copy(saturation = v)
    HslChannel.LUMINANCE -> copy(luminance = v)
}

@Composable
fun MixPanel(edit: EditState, model: EditorViewModel) {
    var band by rememberSaveable { mutableStateOf(HslBand.RED) }
    var channel by rememberSaveable { mutableStateOf(HslChannel.SATURATION) }
    val shift = edit.hsl(band)
    val value = shift.get(channel)
    Column {
        PanelHeader(
            "${band.label} ${channel.label.lowercase()}", signed(value), value != 0f,
            onReset = { model.apply { it.withHsl(band, it.hsl(band).with(channel, 0f)) } },
            groupLabel = "mix",
            groupChanged = edit.hsl.isNotEmpty(),
            onResetGroup = { model.apply { it.resetHsl() } },
        )
        key(band, channel) {
            RulerDial(
                "${band.label} ${channel.label}", value, -100f..100f, 1f, signed(value),
                onChange = { v -> model.preview { it.withHsl(band, it.hsl(band).with(channel, v)) } },
                onFinished = model::commit,
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.s), horizontalArrangement = Arrangement.SpaceBetween) {
            HslBand.entries.forEach { item ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .selectable(item == band, role = Role.RadioButton) { band = item }
                        .semantics { contentDescription = item.label + if (item in edit.hsl) ", changed" else "" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(if (item == band) 32.dp else 24.dp)
                            .then(if (item == band) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, MaterialTheme.shapes.extraLarge) else Modifier)
                            .padding(if (item == band) 4.dp else 0.dp)
                            .clip(MaterialTheme.shapes.extraLarge)
                            .background(Color.hsl(item.centerHue, 0.65f, 0.52f)),
                    )
                    if (item in edit.hsl) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).size(4.dp)
                                .clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
        Strip {
            HslChannel.entries.forEach { item ->
                Choice(item.label, item == channel, { channel = item }, changed = shift.get(item) != 0f)
            }
        }
    }
}

@Composable
fun CurvePanel(edit: EditState, model: EditorViewModel, curveHeight: androidx.compose.ui.unit.Dp) {
    var channel by rememberSaveable { mutableStateOf(CurveChannel.LUMINANCE) }
    Column {
        // Header, control, then choices: the same order as the other tools.
        Row(Modifier.fillMaxWidth().height(48.dp).padding(start = Space.m, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            Text("${channel.label} curve", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ model.apply { it.withCurve(channel, ToneCurve()) } }, enabled = channel in edit.curves) {
                Text("Reset")
            }
            TextButton({ model.apply { it.resetCurves() } }, enabled = edit.curves.isNotEmpty()) { Text("Reset all") }
        }
        CurveEditor(
            channel, edit.curve(channel),
            onChange = { curve -> model.preview { it.withCurve(channel, curve) } },
            onFinished = model::commit,
            modifier = Modifier.fillMaxWidth().height(curveHeight).padding(horizontal = Space.m),
        )
        Strip(Modifier.padding(top = Space.s)) {
            CurveChannel.entries.forEach { item ->
                Choice(item.label, item == channel, { channel = item }, changed = item in edit.curves)
            }
        }
    }
}

@Composable
fun CropPanel(edit: EditState, upright: PixelSize, model: EditorViewModel) {
    val geometry = edit.geometry
    fun change(block: (Geometry) -> Geometry) = model.apply { it.copy(geometry = block(it.geometry)) }
    val degrees = String.format(Locale.US, "%+.1f°", geometry.straightenDegrees)
    Column {
        PanelHeader(
            "Straighten", degrees, geometry.straightenDegrees != 0f,
            onReset = { change { it.copy(straightenDegrees = 0f) } },
            groupLabel = "crop",
            groupChanged = !geometry.isNeutral || geometry.aspect != AspectPreset.FREE,
            onResetGroup = { model.apply { it.resetGeometry() } },
        )
        RulerDial(
            "Straighten", geometry.straightenDegrees,
            -Geometry.MAX_STRAIGHTEN..Geometry.MAX_STRAIGHTEN, 0.1f, degrees,
            onChange = { v -> model.preview { it.copy(geometry = it.geometry.copy(straightenDegrees = v)) } },
            onFinished = model::commit,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            AppIconButton(AppIcons.Rotate, "Rotate 90 degrees clockwise", { change { it.rotateClockwise() } })
            Spacer(Modifier.width(Space.s))
            AppIconButton(AppIcons.FlipHorizontal, "Flip horizontally", { change { it.mirrorHorizontally() } })
            Spacer(Modifier.width(Space.s))
            AppIconButton(AppIcons.FlipVertical, "Flip vertically", { change { it.mirrorVertically() } })
        }
        Strip {
            AspectPreset.entries.forEach { preset ->
                Choice(preset.label, preset == geometry.aspect, { change { it.withAspect(preset, upright) } })
            }
        }
    }
}
