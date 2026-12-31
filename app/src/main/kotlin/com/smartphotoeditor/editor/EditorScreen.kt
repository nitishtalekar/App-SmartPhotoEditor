package com.smartphotoeditor.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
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
import kotlin.math.abs
import kotlinx.coroutines.launch

@Composable
fun EditorScreen(model: EditorViewModel, export: ExportViewModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val renderError by model.engine.error.collectAsStateWithLifecycle()
    val analysis by model.analysis.collectAsStateWithLifecycle()
    val smart by model.smart.state.collectAsStateWithLifecycle()
    val grading by model.grading.state.collectAsStateWithLifecycle()
    val creative by model.creative.state.collectAsStateWithLifecycle()
    // Null shows the recipe: everything that is on the photo.
    var job by rememberSaveable { mutableStateOf<Section?>(null) }
    var info by rememberSaveable { mutableStateOf(false) }
    var stop by rememberSaveable { mutableStateOf(Stop.HALF) }
    var tool by rememberSaveable { mutableStateOf(Tool.LIGHT) }
    var split by rememberSaveable { mutableStateOf(false) }
    var exporting by rememberSaveable { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.saveThumbnail() }

    val project = state.project
    val upright = state.uprightSize

    BackHandler(enabled = stop != Stop.HALF || info || job != null) {
        when {
            stop != Stop.HALF -> stop = Stop.HALF
            info -> info = false
            else -> job = null
        }
    }

    fun open(next: Section?) {
        job = next
        info = false
        if (stop == Stop.DOWN) stop = Stop.HALF
    }

    Column(
        Modifier.fillMaxSize().background(LocalCanvasColor.current)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        TopBar(
            state = state,
            split = split,
            info = info,
            onBack = onBack,
            onUndo = model::undo,
            onRedo = model::redo,
            onSplit = { split = !split },
            onInfo = {
                // Asking for information while the controls are down brings them up.
                info = !info || stop == Stop.DOWN
                if (stop == Stop.DOWN) stop = Stop.HALF
            },
            onExport = { exporting = true },
        )
        when {
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.loadError != null -> Message(state.loadError!!, action = "Back to library", onAction = onBack)
            upright != null -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val landscape = maxWidth > maxHeight
                val height = maxHeight
                val curveHeight = (height * if (landscape) 0.55f else 0.26f).coerceIn(160.dp, 260.dp)
                // Fixed per position, so the photo does not jump as the controls change.
                val halfHeight = (height * 0.46f).coerceIn(260.dp, 440.dp)
                // Fully up still leaves room to see the whole photo.
                val navigation = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val upHeight = (height - HandleHeight - JobBarHeight - navigation - 180.dp).coerceAtLeast(halfHeight)
                val cropping = job == Section.EDIT && tool == Tool.CROP && !info && stop != Stop.DOWN

                val preview: @Composable (Modifier) -> Unit = { modifier ->
                    Box(modifier) {
                        PreviewArea(
                            engine = model.engine,
                            edit = grading.peek ?: state.edit,
                            upright = upright,
                            interactive = state.draft != null,
                            cropping = cropping,
                            splitCompare = split,
                            onCropChange = { crop -> model.preview { it.copy(geometry = it.geometry.copy(crop = crop)) } },
                            onCropCommit = model::commit,
                            modifier = Modifier.fillMaxSize(),
                            reading = job == Section.ENHANCE && smart.working && smart.session == null ||
                                job == Section.GRADE && grading.designing,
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

                val panel: @Composable () -> Unit = {
                    val scroll = key(job, tool, info) { rememberScrollState() }
                    val scrolling = Modifier.fillMaxSize().verticalScroll(scroll)
                    val edit = state.edit
                    when {
                        info -> Column(Modifier.fillMaxSize()) {
                            PanelTitle("About this photo") {
                                AppIconButton(AppIcons.Close, "Close photo information", { info = false })
                            }
                            LaunchedEffect(Unit) { model.analyze() }
                            AnalysisPanel(analysis, onRetry = model::analyze, modifier = scrolling)
                        }
                        job == null -> {
                            // The recipe offers suggestions for an untouched photo, so it needs them ready.
                            LaunchedEffect(smart.session == null) { model.smart.open() }
                            RecipePanel(model, state.history.present, smart, onOpen = { section, at ->
                                at?.let { tool = it }
                                open(section)
                            })
                        }
                        else -> Column(Modifier.fillMaxSize()) {
                            val current = job!!
                            PanelTitle(current.label) {
                                TextButton({ open(null) }) {
                                    Icon(AppIcons.Check, null, Modifier.size(18.dp))
                                    Text("Done", Modifier.padding(start = Space.xs))
                                }
                            }
                            if (current == Section.EDIT) EditTools(tool) { tool = it }
                            Box(Modifier.weight(1f).then(scrolling)) {
                                when (current) {
                                    Section.ENHANCE -> {
                                        LaunchedEffect(Unit) { model.smart.open() }
                                        SmartPanel(smart, state.history.present, model.smart)
                                    }
                                    Section.GRADE -> {
                                        // Corrections and framing decide what the looks are rendered from.
                                        LaunchedEffect(state.history.present.copy(grade = null, creative = null)) { model.grading.refresh() }
                                        GradePanel(grading, edit, model.grading, curveHeight)
                                    }
                                    Section.EDIT -> when (tool) {
                                        Tool.LIGHT -> AdjustmentPanel(AdjustmentCategory.LIGHT, edit, model)
                                        Tool.COLOR -> AdjustmentPanel(AdjustmentCategory.COLOR, edit, model)
                                        Tool.EFFECTS -> AdjustmentPanel(AdjustmentCategory.EFFECTS, edit, model)
                                        Tool.DETAIL -> AdjustmentPanel(AdjustmentCategory.DETAIL, edit, model)
                                        // In landscape the whole curve has to fit: dragging on it cannot scroll the panel.
                                        Tool.CURVE -> CurvePanel(
                                            edit, model,
                                            if (landscape) (height - 250.dp).coerceIn(96.dp, 280.dp) else curveHeight - Space.l,
                                        )
                                        Tool.MIX -> MixPanel(edit, model)
                                        Tool.CROP -> CropPanel(edit, upright, model)
                                    }
                                    Section.CREATIVE -> {
                                        LaunchedEffect(state.history.present.copy(creative = null)) { model.creative.refresh() }
                                        CreativePanel(creative, edit, model.creative)
                                    }
                                    Section.ANALYSE -> Unit
                                }
                            }
                        }
                    }
                }

                val sheet: @Composable (Modifier, @Composable () -> Unit) -> Unit = { modifier, content ->
                    Column(
                        modifier
                            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .navigationBarsPadding(),
                    ) {
                        content()
                        JobBar(if (info || stop == Stop.DOWN) null else job, onSelect = { open(it) })
                    }
                }

                if (landscape) {
                    // Beside the photo there is nothing to drag up, so the panel folds away sideways.
                    Row(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxHeight())
                        SideHandle(open = stop != Stop.DOWN) { stop = if (stop == Stop.DOWN) Stop.HALF else Stop.DOWN }
                        if (stop != Stop.DOWN) {
                            sheet(Modifier.width(400.dp).fillMaxHeight()) {
                                Box(Modifier.weight(1f).fillMaxWidth().padding(top = Space.s)) { panel() }
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxWidth())
                        sheet(Modifier.fillMaxWidth()) {
                            SlidingPanel(stop, halfHeight, upHeight, onStop = { stop = it }) { panel() }
                        }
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
    info: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSplit: () -> Unit,
    onInfo: () -> Unit,
    onExport: () -> Unit,
) {
    val ready = state.project != null
    val accent = MaterialTheme.colorScheme.primary
    val plain = MaterialTheme.colorScheme.onSurface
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
            tint = if (split) accent else Color.Unspecified,
        )
        AppIconButton(AppIcons.Info, "About this photo", onInfo, enabled = ready, tint = if (info) accent else Color.Unspecified)
        AppIconButton(AppIcons.Export, "Export", onExport, enabled = ready, tint = if (ready) accent else plain.copy(alpha = 0.38f))
    }
}

@Composable
private fun PanelTitle(title: String, action: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).padding(start = Space.m, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        action()
    }
}

/** Where the panel rests. [DOWN] leaves only the jobs, so the photo has the screen. */
private enum class Stop { DOWN, HALF, UP }

private val HandleHeight = 28.dp
private val JobBarHeight = 68.dp

/**
 * The panel and the handle that moves it. It follows the finger and settles at the nearest
 * [Stop], carried on by a flick; a tap puts it down or brings it back. The photo takes
 * whatever height is left, so it is resized and never covered.
 */
@Composable
private fun SlidingPanel(
    stop: Stop,
    half: Dp,
    up: Dp,
    onStop: (Stop) -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val heights = with(density) { listOf(0f, half.toPx(), up.toPx()) }
    val height = remember { Animatable(heights[stop.ordinal]) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(stop, heights) { height.animateTo(heights[stop.ordinal]) }

    Box(
        Modifier
            .fillMaxWidth()
            .height(HandleHeight)
            .draggable(
                rememberDraggableState { delta ->
                    scope.launch { height.snapTo((height.value - delta).coerceIn(0f, heights.last())) }
                },
                Orientation.Vertical,
                onDragStopped = { velocity ->
                    val aim = height.value - velocity * FLICK_SECONDS
                    val next = Stop.entries.minBy { abs(heights[it.ordinal] - aim) }
                    onStop(next)
                    // Also settles a drag that ends where it began.
                    height.animateTo(heights[next.ordinal])
                },
            )
            .clickable(onClickLabel = if (stop == Stop.DOWN) "Show controls" else "Hide controls") {
                onStop(if (stop == Stop.DOWN) Stop.HALF else Stop.DOWN)
            }
            .semantics {
                contentDescription = "Controls panel"
                stateDescription = when (stop) {
                    Stop.DOWN -> "Hidden"
                    Stop.HALF -> "Half height"
                    Stop.UP -> "Full height"
                }
                customActions = listOfNotNull(
                    Stop.entries.getOrNull(stop.ordinal + 1)?.let { CustomAccessibilityAction("Raise") { onStop(it); true } },
                    Stop.entries.getOrNull(stop.ordinal - 1)?.let { CustomAccessibilityAction("Lower") { onStop(it); true } },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp, 4.dp).background(MaterialTheme.colorScheme.outline, CircleShape))
    }
    Box(Modifier.fillMaxWidth().height(with(density) { height.value.toDp() }).clipToBounds()) { content() }
}

@Composable
private fun SideHandle(open: Boolean, onToggle: () -> Unit) {
    Box(
        Modifier
            .width(HandleHeight)
            .fillMaxHeight()
            .clickable(onClickLabel = if (open) "Hide controls" else "Show controls", onClick = onToggle)
            .semantics { contentDescription = "Controls panel" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(4.dp, 40.dp).background(MaterialTheme.colorScheme.outline, CircleShape))
    }
}

private const val FLICK_SECONDS = 0.15f

/** The four jobs, always in reach under the panel. */
@Composable
private fun JobBar(selected: Section?, onSelect: (Section) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        listOf(
            Section.ENHANCE to AppIcons.Enhance,
            Section.GRADE to AppIcons.Grade,
            Section.EDIT to AppIcons.Edit,
            Section.CREATIVE to AppIcons.Creative,
        ).forEach { (section, icon) ->
            val active = section == selected
            val fill by animateColorAsState(if (active) colors.primary else colors.surfaceContainerHigh, label = "jobFill")
            val tint = if (active) colors.onPrimary else colors.onSurface
            // Icon over label, so four jobs fit a narrow screen.
            Column(
                Modifier
                    .weight(1f)
                    .height(52.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(fill)
                    .selectable(active, role = Role.Tab) { onSelect(section) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, null, Modifier.size(20.dp), tint = tint)
                Text(section.label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
            }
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
