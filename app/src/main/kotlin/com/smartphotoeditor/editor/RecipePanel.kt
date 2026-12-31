package com.smartphotoeditor.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.AdjustmentCategory
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.HslShift
import com.smartphotoeditor.model.ToneCurve
import com.smartphotoeditor.ui.AppIconButton
import com.smartphotoeditor.ui.AppIcons
import com.smartphotoeditor.ui.Space
import com.smartphotoeditor.ui.Thinking
import kotlin.math.roundToInt

/** One line of the recipe: something that is on the photo, and how to take it off again. */
private data class Applied(
    val icon: ImageVector,
    val name: String,
    val value: String,
    val section: Section,
    val tool: Tool? = null,
    val on: Boolean = true,
    val remove: () -> Unit,
)

private fun AdjustmentCategory.tool() = when (this) {
    AdjustmentCategory.LIGHT -> Tool.LIGHT
    AdjustmentCategory.COLOR -> Tool.COLOR
    AdjustmentCategory.EFFECTS -> Tool.EFFECTS
    AdjustmentCategory.DETAIL -> Tool.DETAIL
}

private fun Tool.icon() = when (this) {
    Tool.CROP -> AppIcons.Crop
    Tool.LIGHT -> AppIcons.Light
    Tool.COLOR -> AppIcons.Color
    Tool.EFFECTS -> AppIcons.Effects
    Tool.DETAIL -> AppIcons.Detail
    Tool.CURVE -> AppIcons.Curve
    Tool.MIX -> AppIcons.Mix
}

/**
 * Suggestions, the colour look and manual changes, in the order they are rendered. A value that
 * a suggestion wrote is listed once, under the suggestion, not again as a manual change.
 */
private fun recipe(model: EditorViewModel, edit: EditState, smart: SmartState): List<Applied> = buildList {
    val session = smart.session
    val selection = smart.selection
    val corrected = edit.correctionsEnabled
    if (session != null && selection != null) {
        session.plans.find { it.look == selection.look }?.items.orEmpty()
            .filter { it.kind in selection.enabled }
            .forEach { item ->
                add(
                    Applied(
                        AppIcons.Enhance, item.name, "${(selection.intensity(item.kind) * 100).roundToInt()}%",
                        Section.ENHANCE, on = corrected,
                    ) { model.smart.toggle(item.kind) },
                )
            }
    }
    edit.grade?.let { grade ->
        add(
            Applied(
                AppIcons.Grade, grade.style.name, "${(grade.intensity * 100).roundToInt()}%",
                Section.GRADE, on = grade.enabled,
            ) { model.grading.clear() },
        )
    }
    fun fromSuggestion(value: (EditState) -> Any): Boolean =
        session != null && value(edit) == value(session.written) && value(session.written) != value(session.base)

    edit.adjustments.forEach { (adjustment, value) ->
        if (fromSuggestion { it[adjustment] }) return@forEach
        val tool = adjustment.category.tool()
        add(
            Applied(tool.icon(), adjustment.label, adjustment.format(value), Section.EDIT, tool, corrected) {
                model.apply { it.reset(adjustment) }
            },
        )
    }
    edit.hsl.keys.forEach { band ->
        if (fromSuggestion { it.hsl(band) }) return@forEach
        add(
            Applied(AppIcons.Mix, "${band.label} mix", "", Section.EDIT, Tool.MIX, corrected) {
                model.apply { it.withHsl(band, HslShift()) }
            },
        )
    }
    edit.curves.keys.forEach { channel ->
        add(
            Applied(AppIcons.Curve, "${channel.label} curve", "", Section.EDIT, Tool.CURVE, corrected) {
                model.apply { it.withCurve(channel, ToneCurve()) }
            },
        )
    }
    if (!edit.geometry.isNeutral) {
        add(Applied(AppIcons.Crop, "Crop and rotate", "", Section.EDIT, Tool.CROP) { model.apply { it.resetGeometry() } })
    }
    edit.creative?.let {
        add(Applied(AppIcons.Creative, "${it.style.group.label}: ${it.style.label}", "", Section.CREATIVE) { model.creative.clear() })
    }
}

/** Everything that is on the photo. An untouched photo is offered its suggestions instead. */
@Composable
fun RecipePanel(model: EditorViewModel, edit: EditState, smart: SmartState, onOpen: (Section, Tool?) -> Unit) {
    val rows = recipe(model, edit, smart)
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(start = Space.m, end = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (rows.isEmpty()) "Suggested for this photo" else "On this photo",
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            if (!edit.isNeutral) TextButton(model::resetAll) { Text("Clear all") }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            rows.forEach { row -> AppliedRow(row, onOpen) }
            val selection = smart.selection
            val items = smart.session?.plans?.find { it.look == selection?.look }?.items.orEmpty()
            // Suggestions not yet taken stay listed under what has been applied.
            val waiting = items.any { it.kind !in selection?.enabled.orEmpty() }
            when {
                smart.error != null -> Note(smart.error)
                items.isEmpty() && (smart.working || smart.session == null) ->
                    Thinking("Looking at your photo", Modifier.padding(horizontal = Space.m, vertical = Space.xs))
                items.isEmpty() && rows.isEmpty() -> Note("Nothing needs fixing. Try Color for a different mood.")
                waiting -> {
                    if (rows.isNotEmpty()) Heading("Also suggested")
                    SuggestionList(smart, edit, model.smart, offOnly = true)
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        Modifier.padding(start = Space.m, top = Space.m, bottom = Space.xs).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = Space.m, vertical = Space.s),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AppliedRow(row: Applied, onOpen: (Section, Tool?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = Space.xs)
            .clip(MaterialTheme.shapes.medium)
            .background(colors.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .clickable(role = Role.Button, onClickLabel = "Change") { onOpen(row.section, row.tool) }
                .alpha(if (row.on) 1f else 0.5f)
                .padding(start = Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(row.icon, null, Modifier.size(20.dp), tint = colors.primary)
            Text(
                row.name,
                Modifier.weight(1f).padding(horizontal = Space.s),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (row.on) row.value else "Off",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
        }
        AppIconButton(AppIcons.Close, "Remove ${row.name}", row.remove)
    }
}
