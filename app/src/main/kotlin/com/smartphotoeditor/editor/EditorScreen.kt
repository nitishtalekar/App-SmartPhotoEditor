package com.smartphotoeditor.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartphotoeditor.export.ExportSheet
import com.smartphotoeditor.export.ExportViewModel
import com.smartphotoeditor.model.AdjustmentCategory
import com.smartphotoeditor.ui.AppIconButton
import com.smartphotoeditor.ui.AppIcons
import com.smartphotoeditor.ui.Message
import com.smartphotoeditor.ui.Space

@Composable
fun EditorScreen(model: EditorViewModel, export: ExportViewModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val renderError by model.engine.error.collectAsStateWithLifecycle()
    val analysis by model.analysis.collectAsStateWithLifecycle()
    val smart by model.smart.state.collectAsStateWithLifecycle()
    val grading by model.grading.state.collectAsStateWithLifecycle()
    var tool by rememberSaveable { mutableStateOf(Tool.LIGHT) }
    var split by rememberSaveable { mutableStateOf(false) }
    var exporting by rememberSaveable { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.saveThumbnail() }

    val project = state.project
    val upright = state.uprightSize

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        TopBar(
            title = project?.name.orEmpty(),
            state = state,
            split = split,
            onBack = onBack,
            onUndo = model::undo,
            onRedo = model::redo,
            onSplit = { split = !split },
            onResetAll = model::resetAll,
            onExport = { exporting = true },
        )
        when {
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.loadError != null -> Message(state.loadError!!, action = "Back to library", onAction = onBack)
            upright != null -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val landscape = maxWidth > maxHeight
                val curveHeight = (maxHeight * if (landscape) 0.55f else 0.28f).coerceIn(160.dp, 280.dp)
                val analysisHeight = maxHeight * 0.48f

                val preview: @Composable (Modifier) -> Unit = { modifier ->
                    Box(modifier) {
                        PreviewArea(
                            engine = model.engine,
                            edit = grading.peek ?: smart.peek ?: state.edit,
                            upright = upright,
                            interactive = state.draft != null,
                            cropping = tool == Tool.CROP,
                            splitCompare = split,
                            onCropChange = { crop -> model.preview { it.copy(geometry = it.geometry.copy(crop = crop)) } },
                            onCropCommit = model::commit,
                            modifier = Modifier.fillMaxSize(),
                            before = grading.pinned.takeIf { tool == Tool.GRADE },
                        )
                        renderError?.let {
                            Text(
                                it,
                                Modifier.align(Alignment.BottomCenter).padding(Space.m)
                                    .background(MaterialTheme.colorScheme.surface).padding(Space.m),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
                val controls: @Composable (Modifier) -> Unit = { modifier ->
                    Column(modifier.background(MaterialTheme.colorScheme.surface)) {
                        val panel = Modifier.fillMaxWidth().then(
                            if (landscape) Modifier.weight(1f).verticalScroll(rememberScrollState()) else Modifier,
                        )
                        Box(panel) {
                            val edit = state.edit
                            when (tool) {
                                Tool.ENHANCE -> {
                                    LaunchedEffect(Unit) { model.smart.open() }
                                    SmartPanel(
                                        smart, state.history.present, model.smart,
                                        onFineTune = { tool = it },
                                        modifier = if (landscape) Modifier else
                                            Modifier.height(analysisHeight).verticalScroll(rememberScrollState()),
                                    )
                                }
                                Tool.GRADE -> {
                                    // Corrections and framing decide what the looks are rendered from.
                                    LaunchedEffect(state.history.present.copy(grade = null)) { model.grading.refresh() }
                                    GradePanel(
                                        grading, edit, model.grading, curveHeight,
                                        modifier = if (landscape) Modifier else
                                            Modifier.height(analysisHeight).verticalScroll(rememberScrollState()),
                                    )
                                }
                                Tool.ANALYZE -> {
                                    LaunchedEffect(Unit) { model.analyze() }
                                    // Landscape scrolls the whole panel already.
                                    AnalysisPanel(
                                        analysis,
                                        onRetry = model::analyze,
                                        modifier = if (landscape) Modifier else
                                            Modifier.height(analysisHeight).verticalScroll(rememberScrollState()),
                                    )
                                }
                                Tool.LIGHT -> AdjustmentPanel(AdjustmentCategory.LIGHT, edit, model)
                                Tool.COLOR -> AdjustmentPanel(AdjustmentCategory.COLOR, edit, model)
                                Tool.EFFECTS -> AdjustmentPanel(AdjustmentCategory.EFFECTS, edit, model)
                                Tool.DETAIL -> AdjustmentPanel(AdjustmentCategory.DETAIL, edit, model)
                                Tool.CURVE -> CurvePanel(edit, model, curveHeight)
                                Tool.MIX -> MixPanel(edit, model)
                                Tool.CROP -> CropPanel(edit, upright, model)
                            }
                        }
                        ToolBar(tool) { tool = it }
                    }
                }

                if (landscape) {
                    Row(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxHeight())
                        controls(Modifier.width(400.dp).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxWidth())
                        controls(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    if (exporting && project != null && upright != null) {
        ExportSheet(export, project, state.history.present, upright, onDismiss = { exporting = false })
    }
}

@Composable
private fun TopBar(
    title: String,
    state: EditorUiState,
    split: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSplit: () -> Unit,
    onResetAll: () -> Unit,
    onExport: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val ready = state.project != null
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        AppIconButton(AppIcons.Back, "Back to library", onBack)
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        AppIconButton(AppIcons.Undo, "Undo", onUndo, enabled = state.history.canUndo)
        AppIconButton(AppIcons.Redo, "Redo", onRedo, enabled = state.history.canRedo)
        AppIconButton(
            AppIcons.Compare,
            if (split) "Turn off split comparison" else "Compare with original",
            onSplit,
            enabled = ready,
            tint = if (split) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Unspecified,
        )
        Box {
            AppIconButton(AppIcons.More, "More options", { menu = true }, enabled = ready)
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Reset all edits") },
                    enabled = !state.history.present.isNeutral,
                    onClick = { menu = false; onResetAll() },
                )
            }
        }
        Button(onExport, enabled = ready, shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(end = Space.xs)) {
            Text("Export")
        }
    }
}

@Composable
private fun ToolBar(selected: Tool, onSelect: (Tool) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp)) {
        // Equal shares; on narrow screens the bar scrolls rather than squeezing touch targets.
        val itemWidth = (maxWidth / Tool.entries.size).coerceAtLeast(48.dp)
        Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            Tool.entries.forEach { tool ->
                val color =
                    if (tool == selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.width(itemWidth).fillMaxHeight().selectable(tool == selected, role = Role.Tab) { onSelect(tool) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier.background(
                            if (tool == selected) MaterialTheme.colorScheme.surfaceContainerHighest else androidx.compose.ui.graphics.Color.Transparent,
                            MaterialTheme.shapes.large,
                        ).padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        val icon = when (tool) {
                            Tool.ENHANCE -> AppIcons.Enhance
                            Tool.GRADE -> AppIcons.Grade
                            Tool.ANALYZE -> AppIcons.Analyze
                            Tool.CROP -> AppIcons.Crop
                            Tool.LIGHT -> AppIcons.Light
                            Tool.COLOR -> AppIcons.Color
                            Tool.EFFECTS -> AppIcons.Effects
                            Tool.DETAIL -> AppIcons.Detail
                            Tool.CURVE -> AppIcons.Curve
                            Tool.MIX -> AppIcons.Mix
                        }
                        Icon(icon, null, Modifier.size(22.dp), tint = color)
                    }
                    Text(tool.label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
                }
            }
        }
    }
}
