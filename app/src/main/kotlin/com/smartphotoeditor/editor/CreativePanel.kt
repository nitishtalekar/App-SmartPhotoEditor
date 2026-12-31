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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.Creative
import com.smartphotoeditor.model.CreativeGroup
import com.smartphotoeditor.model.CreativeStyle
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.ui.AppIcons
import com.smartphotoeditor.ui.AppSlider
import com.smartphotoeditor.ui.Space

/** Two levels: a row of options, and under it the styles of the one that is open. */
@Composable
fun CreativePanel(state: CreativeUiState, edit: EditState, creative: CreativeController) {
    val applied = edit.creative
    var open by rememberSaveable { mutableStateOf(applied?.style?.group) }

    // The panel around this one already scrolls.
    Column(Modifier.fillMaxWidth()) {
        state.error?.let {
            Text(it, Modifier.padding(Space.m), color = MaterialTheme.colorScheme.error)
        }
        Strip {
            CreativeGroup.entries.forEach { group ->
                val styles = CreativeStyle.of(group)
                Tile(
                    group.label,
                    // The option shows the style in use, so the photo's effect can be found again.
                    state.thumbnails[applied?.style?.takeIf { it.group == group } ?: styles.first()],
                    selected = group == open,
                    marked = applied?.style?.group == group,
                    size = 56.dp,
                    shape = CircleShape,
                    scale = ContentScale.Crop,
                ) { open = if (open == group) null else group }
            }
        }
        open?.let { group ->
            // Keyed so each option's row starts at its beginning.
            key(group) {
                Strip {
                    CreativeStyle.of(group).forEach { style ->
                        Tile(
                            style.label,
                            state.thumbnails[style],
                            selected = applied?.style == style,
                            marked = false,
                            size = 80.dp,
                            shape = MaterialTheme.shapes.medium,
                            // Captions and frames sit at the edges, so the whole picture is shown.
                            scale = ContentScale.Fit,
                        ) { creative.select(style) }
                    }
                }
            }
        }
        if (applied != null && applied.style.group == open) Controls(applied, creative)
    }
}

@Composable
private fun Strip(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.s, vertical = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) { content() }
}

@Composable
private fun Tile(
    label: String,
    picture: Bitmap?,
    selected: Boolean,
    marked: Boolean,
    size: Dp,
    shape: Shape,
    scale: ContentScale,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.width(size + 4.dp).selectable(selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Box(
            Modifier
                .size(size)
                .border(2.dp, if (selected) colors.primary else Color.Transparent, shape)
                .padding(3.dp)
                .clip(shape)
                .background(colors.surfaceContainerHigh),
        ) {
            picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = scale) }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected || marked) colors.primary else colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Controls(applied: Creative, creative: CreativeController) {
    val style = applied.style
    var writing by rememberSaveable { mutableStateOf(false) }

    if (style.fields.isNotEmpty()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = Space.xs)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable(role = Role.Button, onClickLabel = "Edit text") { writing = true }
                .heightIn(min = 48.dp)
                .padding(horizontal = Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                applied.lines.filter { it.isNotBlank() }.joinToString("  /  ").ifEmpty { "No text" },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(AppIcons.Edit, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
    style.amountLabel?.let { label ->
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.m), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            AppSlider(
                applied.amount,
                creative::setAmount,
                Modifier.weight(1f).padding(start = Space.m),
                onValueChangeFinished = creative::commit,
            )
        }
    }
    if (writing) Words(applied, onDone = { creative.setLines(it); writing = false }, onDismiss = { writing = false })
}

/** The words are typed in a dialog, which stays clear of the keyboard. */
@Composable
private fun Words(applied: Creative, onDone: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var lines by remember(applied.style) { mutableStateOf(List(applied.style.fields.size) { applied.line(it) }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${applied.style.group.label} text") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                applied.style.fields.forEachIndexed { i, field ->
                    OutlinedTextField(
                        lines[i],
                        { typed -> lines = lines.mapIndexed { at, old -> if (at == i) typed.take(Creative.MAX_LINE) else old } },
                        label = { Text(field.label) },
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = { TextButton({ onDone(lines) }) { Text("Done") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
