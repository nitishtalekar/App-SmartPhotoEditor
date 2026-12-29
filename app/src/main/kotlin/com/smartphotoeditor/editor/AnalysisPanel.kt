package com.smartphotoeditor.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.smartphotoeditor.model.analysis.DetailMetrics
import com.smartphotoeditor.model.analysis.Evidence
import com.smartphotoeditor.model.analysis.Histograms
import com.smartphotoeditor.model.analysis.ImageProfile
import com.smartphotoeditor.model.analysis.ProfileNarrator
import com.smartphotoeditor.model.analysis.ProfileNarrator.decimal
import com.smartphotoeditor.model.analysis.ProfileNarrator.level
import com.smartphotoeditor.model.analysis.ProfileNarrator.percent
import com.smartphotoeditor.model.analysis.Swatch
import com.smartphotoeditor.ui.Choice
import com.smartphotoeditor.ui.Space
import kotlin.math.roundToInt

/** Read-only description of the original photograph. It offers no changes. */
@Composable
fun AnalysisPanel(state: AnalysisState, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = Space.m)) {
        when (state) {
            AnalysisState.Idle, AnalysisState.Running -> Row(
                Modifier.fillMaxWidth().padding(vertical = Space.l),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Analyzing the photo…", Modifier.padding(start = Space.m))
            }
            is AnalysisState.Failed -> {
                Text(state.message, Modifier.padding(top = Space.m), color = MaterialTheme.colorScheme.error)
                TextButton(onRetry) { Text("Try again") }
            }
            is AnalysisState.Ready -> Profile(state.profile)
        }
    }
}

@Composable
private fun ColumnScope.Profile(profile: ImageProfile) {
    val m = profile.measurements
    val lighting = m.lighting
    val color = m.color

    Text(ProfileNarrator.summary(profile), Modifier.padding(top = Space.m), style = MaterialTheme.typography.bodyLarge)
    if (profile.characteristics.isNotEmpty()) {
        Muted(
            profile.characteristics.joinToString(" · ") { ProfileNarrator.name(it.kind) },
            Modifier.padding(top = Space.xs),
        )
    }
    Muted("Describes the original photo, before your edits. Nothing is changed.", Modifier.padding(top = Space.s))

    Heading("Worth checking")
    if (profile.issues.isEmpty()) {
        Text(
            "Nothing stands out technically. Whether it looks the way you want is your call.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    profile.issues.forEach { finding ->
        Expandable(finding.kind.name, ProfileNarrator.title(finding.kind), ProfileNarrator.confidence(finding.confidence)) {
            Text(ProfileNarrator.explanation(finding), style = MaterialTheme.typography.bodyMedium)
            Value("Confidence", "${(finding.confidence * 100).roundToInt()}%")
            EvidenceRows(finding.evidence)
        }
    }

    Heading("Histogram")
    Histogram(lighting.histograms)
    Muted("Pure black ${percent(lighting.shadowClipped)} · Pure white ${percent(lighting.highlightClipped)}")

    Heading("Palette")
    Palette(color.palette)
    Muted(ProfileNarrator.palette(color), Modifier.padding(top = Space.xs))

    Heading("Measurements")
    Expandable("exposure", "Exposure", "Median ${level(lighting.median)} of 100") {
        val p = lighting.percentiles
        val z = lighting.zones
        Value("Mean brightness", level(lighting.mean))
        Value("Median brightness", level(lighting.median))
        Value("Black point · white point", "${level(lighting.blackPoint)} · ${level(lighting.whitePoint)}")
        Value("Percentiles 1 · 5 · 25", "${level(p.p01)} · ${level(p.p05)} · ${level(p.p25)}")
        Value("Percentiles 75 · 95 · 99", "${level(p.p75)} · ${level(p.p95)} · ${level(p.p99)}")
        Value("Tonal range in the file", "${decimal(lighting.dynamicRangeStops)} stops")
        Value("Blacks", percent(z.blacks))
        Value("Shadows", percent(z.shadows))
        Value("Midtones", percent(z.midtones))
        Value("Highlights", percent(z.highlights))
        Value("Whites", percent(z.whites))
    }
    Expandable("contrast", "Contrast", ProfileNarrator.contrast(lighting)) {
        Value("Global (standard deviation)", level(lighting.contrast))
        Value("Spread, 5th to 95th percentile", level(lighting.spread))
        Value("Local contrast", level(lighting.localContrast))
        Value("Center · surround brightness", "${level(lighting.centerMedian)} · ${level(lighting.surroundMedian)}")
    }
    Expandable("color", "Color and saturation", ProfileNarrator.saturation(color)) {
        Value("Mean saturation", percent(color.meanSaturation))
        Value("Highly saturated area", percent(color.highlySaturated))
        Value("Mean chroma", decimal(color.meanChroma))
        Muted("Saturation distribution, gray to pure", Modifier.padding(top = Space.s))
        Bars(color.saturationBins, "Saturation distribution")
        Value("Estimated color temperature", color.estimatedKelvin?.let { "about $it K" } ?: "Not meaningful here")
        Muted("An estimate of the picture's overall tint, not a reading of the light.")
        Value("Average a* · b*", "${decimal(color.average.a)} · ${decimal(color.average.b)}")
        Value("Red · blue relative to green", "${decimal(color.redToGreen)} · ${decimal(color.blueToGreen)}")
        Value("Near-gray area", percent(color.nearNeutral))
        val c = color.clipping
        Value("Maxed R · G · B", "${percent(c.redHigh)} · ${percent(c.greenHigh)} · ${percent(c.blueHigh)}")
        Value("Empty R · G · B", "${percent(c.redLow)} · ${percent(c.greenLow)} · ${percent(c.blueLow)}")
        color.hueBands.filter { it.fraction >= 0.01f }.sortedByDescending { it.fraction }.forEach {
            Value(
                "${it.band.label}: area · saturation · brightness",
                "${percent(it.fraction)} · ${level(it.saturation)} · ${level(it.luminance)}",
            )
        }
    }
    Expandable(
        "detail", "Detail and noise",
        "${ProfileNarrator.sharpness(m.detail)} · noise ${ProfileNarrator.noise(m.detail).lowercase()}",
    ) {
        val d = m.detail
        Value("Typical edge width", d.edgeWidth?.let { "${decimal(it)} px" } ?: "Not measurable")
        Value("Sharpest edge width", d.sharpestEdgeWidth?.let { "${decimal(it)} px" } ?: "Not measurable")
        Value("Detailed areas that are crisp", percent(d.sharpArea))
        Value("Laplacian variance", d.laplacianVariance.roundToInt().toString())
        Value("Brightness noise", "${decimal(d.lumaNoise)} levels")
        Value("Color noise", "${decimal(d.chromaNoise)} levels")
        Value("Noise measurement reliability", percent(d.noiseReliability))
        Value("Smooth · textured area", "${percent(d.smoothArea)} · ${percent(d.texturedArea)}")
        Value("Dark channel (haze cue)", level(d.darkChannel))
        Muted("Where the detail is (brighter means more)", Modifier.padding(top = Space.s))
        DetailMap(d, m.analysedWidth.toFloat() / m.analysedHeight)
        Muted("Measured at ${m.analysedWidth} × ${m.analysedHeight} pixels.")
    }
    if (profile.characteristics.isNotEmpty()) {
        Expandable("basis", "Why these descriptions", "") {
            profile.characteristics.forEach {
                Value(ProfileNarrator.name(it.kind), "${(it.confidence * 100).roundToInt()}% confidence")
                EvidenceRows(it.evidence)
            }
        }
    }
    Box(Modifier.height(Space.m))
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        Modifier.padding(top = Space.l, bottom = Space.s).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Value(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Muted(label, Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun EvidenceRows(evidence: List<Evidence>) {
    evidence.forEach { Value(ProfileNarrator.label(it.measure), ProfileNarrator.format(it.measure, it.value)) }
}

/** A full-width row that reveals [content]; the open state survives rotation. */
@Composable
private fun Expandable(key: String, title: String, summary: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(key = "analysis:$key") { mutableStateOf(false) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = if (open) "Hide details" else "Show details") { open = !open }
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .padding(vertical = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Muted(summary)
        Chevron(open)
    }
    if (open) Column(Modifier.padding(bottom = Space.m), content = content)
}

@Composable
private fun Chevron(open: Boolean) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(12.dp)) {
        val edge = if (open) size.height * 0.65f else size.height * 0.35f
        val point = if (open) size.height * 0.35f else size.height * 0.65f
        val stroke = 1.7.dp.toPx()
        drawLine(color, Offset(1f, edge), Offset(size.width / 2, point), stroke)
        drawLine(color, Offset(size.width / 2, point), Offset(size.width - 1f, edge), stroke)
    }
}

private enum class HistogramMode(val label: String) { LUMA("Brightness"), RGB("Red, green, blue") }

@Composable
private fun Histogram(histograms: Histograms) {
    var mode by rememberSaveable { mutableStateOf(HistogramMode.LUMA) }
    val luma = MaterialTheme.colorScheme.onSurfaceVariant
    val series = when (mode) {
        HistogramMode.LUMA -> listOf(histograms.luma to luma)
        HistogramMode.RGB -> listOf(
            histograms.red to Color(0xFFE5534B),
            histograms.green to Color(0xFF3FA45B),
            histograms.blue to Color(0xFF4C8DEB),
        )
    }
    // Clipping spikes at either end would flatten everything else, so they do not set the scale.
    val peak = series.maxOf { (bins, _) -> bins.subList(1, 255).max() }.coerceAtLeast(1)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .semantics { contentDescription = "Histogram of ${mode.label.lowercase()}, dark on the left" },
    ) {
        series.forEach { (bins, color) ->
            val path = Path().apply {
                moveTo(0f, size.height)
                bins.forEachIndexed { i, count ->
                    lineTo(i * size.width / 255f, size.height * (1f - (count.toFloat() / peak).coerceAtMost(1f)))
                }
                lineTo(size.width, size.height)
                close()
            }
            drawPath(path, color, alpha = if (series.size == 1) 0.8f else 0.45f)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        HistogramMode.entries.forEach { item -> Choice(item.label, item == mode, { mode = item }) }
    }
}

@Composable
private fun Palette(swatches: List<Swatch>) {
    val description = "Main colors: " + swatches.joinToString {
        "#%06X %s".format(it.argb and 0xFFFFFF, percent(it.fraction))
    }
    Row(
        Modifier.fillMaxWidth().height(32.dp).clip(MaterialTheme.shapes.small)
            .semantics { contentDescription = description },
    ) {
        swatches.forEach { Box(Modifier.weight(it.fraction).fillMaxHeight().background(Color(it.argb))) }
    }
}

@Composable
private fun Bars(values: List<Float>, description: String) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val peak = values.max().coerceAtLeast(0.01f)
    Canvas(
        Modifier.fillMaxWidth().height(40.dp).padding(vertical = Space.xs)
            .semantics { contentDescription = description },
    ) {
        val step = size.width / values.size
        values.forEachIndexed { i, value ->
            val height = size.height * value / peak
            drawRect(color, Offset(i * step, size.height - height), Size(step - 2.dp.toPx(), height))
        }
    }
}

@Composable
private fun DetailMap(detail: DetailMetrics, aspect: Float) {
    val color = MaterialTheme.colorScheme.onSurface
    val peak = detail.detailGrid.max().coerceAtLeast(1f)
    val height = 64.dp
    Canvas(
        Modifier.padding(vertical = Space.xs).size(height * aspect.coerceIn(0.6f, 2f), height)
            .semantics { contentDescription = "Map of detail across the photo" },
    ) {
        val w = size.width / DetailMetrics.GRID_COLUMNS
        val h = size.height / DetailMetrics.GRID_ROWS
        detail.detailGrid.forEachIndexed { i, value ->
            drawRect(
                color,
                Offset(i % DetailMetrics.GRID_COLUMNS * w, i / DetailMetrics.GRID_COLUMNS * h),
                Size(w - 1.dp.toPx(), h - 1.dp.toPx()),
                alpha = 0.08f + 0.85f * value / peak,
            )
        }
    }
}
