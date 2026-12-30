package com.smartphotoeditor.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartphotoeditor.export.ExportSheet
import com.smartphotoeditor.export.ExportViewModel
import com.smartphotoeditor.model.AdjustmentCategory
import com.smartphotoeditor.ui.AppIconButton
import com.smartphotoeditor.ui.AppIcons
import com.smartphotoeditor.ui.LocalCanvasColor
import com.smartphotoeditor.ui.Message
import com.smartphotoeditor.ui.Space

@Composable
fun EditorScreen(model: EditorViewModel, export: ExportViewModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val renderError by model.engine.error.collectAsStateWithLifecycle()
    val analysis by model.analysis.collectAsStateWithLifecycle()
    val smart by model.smart.state.collectAsStateWithLifecycle()
    val grading by model.grading.state.collectAsStateWithLifecycle()
    // No section is open at first: the photo gets the screen until something is asked for.
    var section by rememberSaveable { mutableStateOf<Section?>(null) }
    var tool by rememberSaveable { mutableStateOf(Tool.LIGHT) }
    var split by rememberSaveable { mutableStateOf(false) }
    var exporting by rememberSaveable { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.saveThumbnail() }

    val project = state.project
    val upright = state.uprightSize

    BackHandler(enabled = section != null) { section = null }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        TopBar(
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
                            cropping = section == Section.EDIT && tool == Tool.CROP,
                            splitCompare = split,
                            onCropChange = { crop -> model.preview { it.copy(geometry = it.geometry.copy(crop = crop)) } },
                            onCropCommit = model::commit,
                            modifier = Modifier.fillMaxSize(),
                            reading = section == Section.ENHANCE && smart.working && smart.session == null ||
                                section == Section.GRADE && grading.designing,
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
                    // The canvas shows through behind the sheet's rounded corners.
                    Box(modifier.background(LocalCanvasColor.current)) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .then(if (landscape) Modifier.fillMaxHeight() else Modifier)
                                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .navigationBarsPadding(),
                        ) {
                            val scroll = key(section, tool) { rememberScrollState() }
                            val panel = Modifier.fillMaxWidth().then(
                                if (landscape) Modifier.weight(1f).verticalScroll(scroll) else Modifier.animateContentSize(),
                            )
                            // Landscape scrolls the whole panel already.
                            val tall = if (landscape) Modifier else Modifier.height(analysisHeight).verticalScroll(scroll)
                            Box(panel) {
                                val edit = state.edit
                                Box(Modifier.padding(top = if (section == null) 0.dp else Space.s)) {
                                    when (section) {
                                        null -> Unit
                                        Section.ENHANCE -> {
                                            LaunchedEffect(Unit) { model.smart.open() }
                                            SmartPanel(
                                                smart, state.history.present, model.smart,
                                                onFineTune = { tool = it; section = Section.EDIT },
                                                modifier = tall,
                                            )
                                        }
                                        Section.GRADE -> {
                                            // Corrections and framing decide what the looks are rendered from.
                                            LaunchedEffect(state.history.present.copy(grade = null)) { model.grading.refresh() }
                                            GradePanel(grading, edit, model.grading, curveHeight, modifier = tall)
                                        }
                                        Section.ANALYSE -> {
                                            LaunchedEffect(Unit) { model.analyze() }
                                            AnalysisPanel(analysis, onRetry = model::analyze, modifier = tall)
                                        }
                                        Section.EDIT -> when (tool) {
                                            Tool.LIGHT -> AdjustmentPanel(AdjustmentCategory.LIGHT, edit, model)
                                            Tool.COLOR -> AdjustmentPanel(AdjustmentCategory.COLOR, edit, model)
                                            Tool.EFFECTS -> AdjustmentPanel(AdjustmentCategory.EFFECTS, edit, model)
                                            Tool.DETAIL -> AdjustmentPanel(AdjustmentCategory.DETAIL, edit, model)
                                            // In landscape the whole curve has to fit: dragging on it cannot scroll the panel.
                                            Tool.CURVE -> CurvePanel(
                                                edit, model,
                                                if (landscape) (this@BoxWithConstraints.maxHeight - 232.dp).coerceIn(96.dp, 280.dp)
                                                else curveHeight - Space.l,
                                            )
                                            Tool.MIX -> MixPanel(edit, model)
                                            Tool.CROP -> CropPanel(edit, upright, model)
                                        }
                                    }
                                }
                            }
                            if (section == Section.EDIT) EditTools(tool) { tool = it }
                            SectionBar(section) { section = it.takeIf { next -> next != section } }
                        }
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
        Spacer(Modifier.weight(1f))
        AppIconButton(AppIcons.Undo, "Undo", onUndo, enabled = state.history.canUndo)
        AppIconButton(AppIcons.Redo, "Redo", onRedo, enabled = state.history.canRedo)
        AppIconButton(
            AppIcons.Compare,
            if (split) "Turn off split comparison" else "Compare with original",
            onSplit,
            enabled = ready,
            tint = if (split) MaterialTheme.colorScheme.primary else Color.Unspecified,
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
        Button(onExport, enabled = ready, modifier = Modifier.padding(end = Space.xs)) {
            Text("Export")
        }
    }
}

/** The second row under Edit: every manual tool, in equal shares. */
@Composable
private fun EditTools(selected: Tool, onSelect: (Tool) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = Space.s).padding(horizontal = Space.s)) {
        // On narrow screens the row scrolls rather than squeezing touch targets.
        val itemWidth = (maxWidth / Tool.entries.size).coerceAtLeast(48.dp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Tool.entries.forEach { tool ->
                val active = tool == selected
                val fill by animateColorAsState(if (active) colors.primaryContainer else Color.Transparent, label = "toolFill")
                Column(
                    Modifier
                        .width(itemWidth)
                        .heightIn(min = 56.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .selectable(active, role = Role.Tab) { onSelect(tool) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val icon = when (tool) {
                        Tool.CROP -> AppIcons.Crop
                        Tool.LIGHT -> AppIcons.Light
                        Tool.COLOR -> AppIcons.Color
                        Tool.EFFECTS -> AppIcons.Effects
                        Tool.DETAIL -> AppIcons.Detail
                        Tool.CURVE -> AppIcons.Curve
                        Tool.MIX -> AppIcons.Mix
                    }
                    Box(Modifier.size(36.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(20.dp), tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
                    }
                    Text(
                        tool.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (active) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** The bottom bar. One highlight slides between the sections. */
@Composable
private fun SectionBar(selected: Section?, onSelect: (Section) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = Space.s)
            .background(colors.surfaceContainer, CircleShape)
            .padding(Space.xs),
    ) {
        val itemWidth = maxWidth / Section.entries.size
        // Remembered so the highlight fades out where it was when a section is closed.
        var position by rememberSaveable { mutableIntStateOf(selected?.ordinal ?: 0) }
        if (selected != null) position = selected.ordinal
        val offset by animateDpAsState(itemWidth * position, spring(stiffness = Spring.StiffnessMediumLow), label = "highlight")
        val alpha by animateFloatAsState(if (selected == null) 0f else 1f, label = "highlightAlpha")
        Box(
            Modifier
                .offset(x = offset)
                .width(itemWidth)
                .height(56.dp)
                .alpha(alpha)
                .background(colors.primaryContainer, CircleShape),
        )
        Row(Modifier.fillMaxWidth()) {
            Section.entries.forEach { section ->
                val active = section == selected
                val tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
                Column(
                    Modifier
                        .width(itemWidth)
                        .height(56.dp)
                        .clip(CircleShape)
                        .selectable(active, role = Role.Tab) { onSelect(section) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val icon = when (section) {
                        Section.ENHANCE -> AppIcons.Enhance
                        Section.GRADE -> AppIcons.Grade
                        Section.ANALYSE -> AppIcons.Analyze
                        Section.EDIT -> AppIcons.Edit
                    }
                    Icon(icon, null, Modifier.size(22.dp), tint = tint)
                    Text(section.label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
                }
            }
        }
    }
}
