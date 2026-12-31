package com.smartphotoeditor.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.recommend.Composer
import com.smartphotoeditor.model.recommend.Look
import com.smartphotoeditor.model.recommend.Recommendation
import com.smartphotoeditor.model.recommend.RecommendationKind
import com.smartphotoeditor.model.recommend.Selection
import com.smartphotoeditor.ui.AppSlider
import com.smartphotoeditor.ui.SkeletonTile
import com.smartphotoeditor.ui.Thinking
import com.smartphotoeditor.ui.shimmer
import com.smartphotoeditor.ui.Space
import kotlin.math.roundToInt

/** Looks to compare, then the corrections inside the chosen one. Nothing applies until asked. */
@Composable
fun SmartPanel(
    state: SmartState,
    current: EditState,
    smart: SmartController,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        val session = state.session
        val selection = state.selection
        if (state.error != null) {
            Text(state.error, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.error)
            TextButton(smart::refresh, Modifier.padding(horizontal = Space.s)) { Text("Try again") }
        }
        if (session == null || selection == null) {
            if (state.working) {
                Thinking("Trying adjustments on your photo", Modifier.padding(horizontal = Space.m, vertical = Space.xs))
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    repeat(4) { SkeletonTile(Modifier.width(84.dp)) }
                }
            }
            return@Column
        }

        Looks(state, smart)
        if (state.working) {
            Thinking("Still trying other looks", Modifier.padding(horizontal = Space.m, vertical = Space.xs))
        }

        if (current.technical() != session.written.technical() && state.pending == null) {
            Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Muted("You've changed the photo since. Your own settings are kept.", Modifier.weight(1f))
                TextButton(smart::refresh, enabled = !state.working) { Text("Re-evaluate") }
            }
        }

        val items = session.plans.find { it.look == selection.look }?.items.orEmpty()
        val applied = items.count { it.kind in selection.enabled }
        Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    items.isEmpty() -> selection.look.label
                    else -> "${selection.look.label}: $applied of ${items.size} on"
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(smart::reset, enabled = applied > 0) { Text("Reset") }
            TextButton(smart::applyAll, enabled = applied < items.size) { Text("Apply all") }
        }
        Muted(
            when {
                items.isNotEmpty() -> selection.look.description + "."
                state.working -> "Checking…"
                else -> "No corrections stand out. Try a look if you want a different mood."
            },
            Modifier.padding(horizontal = Space.m).padding(bottom = Space.xs),
        )

        SuggestionList(state, current, smart)
    }
}

/** The corrections of the chosen look, each with its switch, reason and strength. */
@Composable
fun SuggestionList(state: SmartState, current: EditState, smart: SmartController, offOnly: Boolean = false) {
    val session = state.session ?: return
    val selection = state.selection ?: return
    var expanded by rememberSaveable { mutableStateOf<RecommendationKind?>(null) }
    Column {
        val items = session.plans.find { it.look == selection.look }?.items.orEmpty()
        items.filter { !offOnly || it.kind !in selection.enabled }.forEach { item ->
            Suggestion(
                item,
                on = item.kind in selection.enabled,
                intensity = selection.intensity(item.kind),
                overridden = Composer.isOverridden(item, current, session.written) && state.pending == null,
                open = expanded == item.kind,
                onOpen = { expanded = if (expanded == item.kind) null else item.kind },
                smart = smart,
            )
        }
    }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Real renders of this photo under each look. */
@Composable
private fun Looks(state: SmartState, smart: SmartController) {
    val session = state.session ?: return
    val selection = state.selection ?: return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        val none = selection.enabled.isEmpty()
        LookTile("Before", state.baseThumbnail, none) { smart.choose(null) }
        session.plans.filter { it.items.isNotEmpty() }.forEach { plan ->
            LookTile(plan.look.label, state.thumbnails[plan.look], !none && selection.look == plan.look) {
                smart.choose(plan.look)
            }
        }
    }
}

@Composable
private fun LookTile(label: String, thumbnail: Bitmap?, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(84.dp)
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(Space.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(76.dp)
                .border(2.dp, if (selected) colors.primary else Color.Transparent, MaterialTheme.shapes.medium)
                .padding(3.dp)
                .clip(MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail == null) Box(Modifier.size(70.dp).shimmer())
            else {
                val image = remember(thumbnail) { thumbnail.asImageBitmap() }
                Image(image, null, Modifier.size(70.dp), contentScale = ContentScale.Crop)
            }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

private fun strength(relevance: Float) = when {
    relevance >= 0.65f -> "Strong suggestion"
    relevance >= 0.45f -> "Worth trying"
    else -> "Minor"
}

private fun parameters(item: Recommendation, intensity: Float): String {
    val applied = Composer.add(EditState(), item, intensity)
    val scalar = item.adjustments.keys.map { "${it.label} ${it.format(applied[it])}" }
    val bands = item.hsl.keys.map {
        val value = applied.hsl(it).saturation.roundToInt()
        "${it.label} saturation ${if (value > 0) "+" else ""}$value"
    }
    return (scalar + bands).joinToString(" · ")
}

@Composable
private fun Suggestion(
    item: Recommendation,
    on: Boolean,
    intensity: Float,
    overridden: Boolean,
    open: Boolean,
    onOpen: () -> Unit,
    smart: SmartController,
) {
    // One rounded block per suggestion: the header and, when open, its details.
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = Space.xs)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClickLabel = if (open) "Hide details" else "Show details", onClick = onOpen)
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .padding(horizontal = Space.m, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.labelLarge)
            Muted(item.issue)
        }
        Switch(on, { smart.toggle(item.kind) }, Modifier.semantics { contentDescription = item.name })
    }
    if (open) Column(Modifier.padding(horizontal = Space.m).padding(bottom = Space.s)) {
        Text(item.explanation, style = MaterialTheme.typography.bodyMedium)
        Muted("${strength(item.relevance)} · ${parameters(item, intensity)}", Modifier.padding(top = Space.xs))
        if (overridden) {
            Muted("You've set this control yourself, so it stays as you left it.", Modifier.padding(top = Space.xs))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppSlider(
                value = intensity,
                onValueChange = { smart.setIntensity(item.kind, (it * 20).roundToInt() / 20f) },
                onValueChangeFinished = smart::commitIntensity,
                valueRange = 0f..Selection.MAX_INTENSITY,
                modifier = Modifier.weight(1f).semantics { contentDescription = "${item.name} intensity" },
            )
            Text(
                "${(intensity * 100).roundToInt()}%",
                Modifier.width(48.dp).padding(start = Space.s),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
    }
}
