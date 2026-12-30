package com.smartphotoeditor.analysis

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.smartphotoeditor.imaging.PhotoSource
import com.smartphotoeditor.model.Adjustment
import com.smartphotoeditor.model.EditState
import com.smartphotoeditor.model.recommend.AdaptiveRecommender
import com.smartphotoeditor.model.recommend.Composer
import com.smartphotoeditor.model.recommend.Look
import com.smartphotoeditor.model.recommend.RecommendationKind
import com.smartphotoeditor.model.recommend.Selection
import com.smartphotoeditor.model.recommend.Statistics
import com.smartphotoeditor.model.recommend.Suggestions
import com.smartphotoeditor.render.ProxyRenderer
import java.io.File
import java.util.Random
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The recommender end to end: real analysis, real shaders, synthetic photos with known faults. */
@RunWith(AndroidJUnit4::class)
class RecommendationTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, "recommend-test").apply { mkdirs() }
    private val repository = AnalysisRepository()

    private fun photo(name: String, pixel: (Int, Int, Random) -> Int): File {
        val folder = File(directory, name).apply { deleteRecursively(); mkdirs() }
        val random = Random(3)
        val pixels = IntArray(WIDTH * HEIGHT) { pixel(it % WIDTH, it / WIDTH, random) }
        val bitmap = Bitmap.createBitmap(pixels, WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        return File(folder, "original.png").also { file ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Blocks of several tones and hues with fine texture, scaled from [low] to [high]. */
    private fun scene(x: Int, y: Int, low: Int, high: Int, red: Float = 1f, blue: Float = 1f): Int {
        val block = (x / 90 + y / 90 * 3) % 7
        val level = low + (high - low) * block / 6 + if ((x / 4 + y / 4) % 2 == 0) 5 else -5
        val tint = if (block == 2) intArrayOf(-25, 5, 25) else if (block == 4) intArrayOf(-15, 25, -20) else intArrayOf(0, 0, 0)
        return Color.rgb(
            ((level + tint[0]) * red).toInt().coerceIn(0, 255),
            (level + tint[1]).coerceIn(0, 255),
            ((level + tint[2]) * blue).toInt().coerceIn(0, 255),
        )
    }

    private fun suggest(file: File, base: EditState = EditState()): Suggestions = runBlocking {
        val profile = repository.profile(file)
        ProxyRenderer(PhotoSource.open(file)).use { AdaptiveRecommender(it).recommend(profile, base).last() }
    }

    private fun Suggestions.suggested() = plans.first { it.look == Look.SUGGESTED }

    private fun Suggestions.applied(look: Look = Look.SUGGESTED): EditState {
        val plan = plans.first { it.look == look }
        return Composer.compose(EditState(), plan, Selection(look, plan.items.mapTo(HashSet()) { it.kind }))
    }

    private fun measure(file: File, edit: EditState) = runBlocking {
        ProxyRenderer(PhotoSource.open(file)).use { Statistics.of(it.render(edit)) }
    }

    @Test fun darkPhotoIsBrightenedWithoutNewClipping() {
        val file = photo("dark") { x, y, _ -> scene(x, y, 5, 110) }
        val edit = suggest(file).applied()
        val before = measure(file, EditState()).image
        val after = measure(file, edit).image
        assertTrue("median ${before.median} -> ${after.median}", after.median > before.median + 0.08f)
        assertTrue(after.clippedHigh < before.clippedHigh + 0.01f)
    }

    @Test fun flatPhotoGainsRange() {
        val file = photo("flat") { x, y, _ -> scene(x, y, 85, 165) }
        val before = measure(file, EditState()).image
        val after = measure(file, suggest(file).applied()).image
        assertTrue("spread ${before.spread} -> ${after.spread}", after.spread > before.spread + 0.1f)
    }

    @Test fun tintedPhotoIsCooledTowardNeutralNotPastIt() {
        val file = photo("warm") { x, y, _ -> scene(x, y, 30, 220, red = 1.16f, blue = 0.78f) }
        val found = suggest(file)
        val balance = found.suggested().items.single { it.kind == RecommendationKind.WHITE_BALANCE }
        assertTrue(balance.adjustments.getValue(Adjustment.TEMPERATURE) < 0f)
        val before = measure(file, EditState()).image
        val after = measure(file, found.applied()).image
        // Removal follows the confidence in the cast, so part of it is meant to stay.
        assertTrue("cast ${before.cast} -> ${after.cast}", after.cast < before.cast * 0.85f)
        assertTrue(after.castB > -4f)
    }

    @Test fun noiseIsReducedAndNotSharpened() {
        val file = photo("noisy") { x, _, random ->
            val v = (90 + x * 60 / WIDTH + random.nextGaussian() * 9).toInt().coerceIn(0, 255)
            Color.rgb(v, v, v)
        }
        val found = suggest(file)
        val kinds = found.suggested().items.map { it.kind }
        assertTrue(kinds.toString(), RecommendationKind.NOISE_REDUCTION in kinds)
        assertTrue(RecommendationKind.SHARPENING !in kinds)
        val before = measure(file, EditState()).detail.noise
        val after = measure(file, found.applied()).detail.noise
        assertTrue("noise $before -> $after", after < before * 0.75f)
    }

    @Test fun wellExposedNeutralPhotoNeedsLittle() {
        val found = suggest(photo("good") { x, y, _ -> scene(x, y, 8, 245) })
        val kinds = found.suggested().items.map { it.kind }
        assertTrue(found.suggested().items.toString(), kinds.size <= 2)
    }

    @Test fun monochromeGetsNoColourChanges() {
        val file = photo("mono") { x, y, _ ->
            val v = 20 + (x / 90 + y / 90 * 3) % 7 * 14
            Color.rgb(v, v, v)
        }
        val colour = setOf(
            Adjustment.TEMPERATURE, Adjustment.TINT, Adjustment.VIBRANCE, Adjustment.SATURATION,
        )
        suggest(file).plans.forEach { plan ->
            plan.items.forEach { item ->
                assertTrue(item.kind.name, item.adjustments.keys.none { it in colour } && item.hsl.isEmpty())
            }
        }
    }

    @Test fun correctionsAlreadyAppliedAreNotOfferedAgain() {
        val file = photo("again") { x, y, _ -> scene(x, y, 5, 110) }
        val first = suggest(file).applied()
        val second = suggest(file, first).suggested()
        val repeated = second.items.sumOf { (it.adjustments[Adjustment.EXPOSURE] ?: 0f).toDouble() }
        assertTrue("further exposure $repeated", repeated < first[Adjustment.EXPOSURE] * 0.4)
    }

    @Test fun resultsAreRepeatable() {
        val file = photo("repeat") { x, y, _ -> scene(x, y, 40, 190, red = 1.1f, blue = 0.85f) }
        assertEquals(suggest(file).plans, suggest(file).plans)
    }

    /**
     * Not a pass or fail test. Put photos in this app's files/eval folder and it writes, for each,
     * what was suggested and a picture of every look. Skipped when the folder is empty.
     */
    @Test fun report() = runBlocking {
        val input = File(context.filesDir, "eval")
        val photos = input.listFiles { f -> f.extension.lowercase() in setOf("jpg", "jpeg", "png") }.orEmpty()
        assumeTrue("No photos to report on", photos.isNotEmpty())
        val output = File(context.filesDir, "eval-out").apply { deleteRecursively(); mkdirs() }
        val report = File(output, "report.txt")
        for (file in photos.sortedBy { it.name }) {
            val name = file.nameWithoutExtension
            val folder = File(directory, "eval-$name").apply { deleteRecursively(); mkdirs() }
            val original = file.copyTo(File(folder, "original.${file.extension}"))
            val profile = repository.profile(original)
            val started = System.currentTimeMillis()
            var first = 0L
            ProxyRenderer(PhotoSource.open(original)).use { renderer ->
                var found: Suggestions? = null
                AdaptiveRecommender(renderer).recommend(profile, EditState()).collect {
                    if (first == 0L) first = System.currentTimeMillis() - started
                    found = it
                }
                val result = found!!
                report.appendText(
                    "== $name  first ${first}ms, all ${System.currentTimeMillis() - started}ms, " +
                        "${result.candidates} renders; issues ${profile.issues.map { "${it.kind} %.2f".format(it.confidence) }}\n",
                )
                suspend fun save(label: String, edit: EditState) {
                    val bitmap = renderer.thumbnail(edit, 600)
                    File(output, "$name-$label.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                }
                val start = Statistics.of(renderer.render(EditState()))
                report.appendText(
                    "  start median %.2f spread %.2f chroma %.1f acutance %.2f noise %.1f/%.1f edgeWidth %s\n".format(
                        start.image.median, start.image.spread, start.image.chroma, start.detail.acutance,
                        start.detail.noise, start.detail.chromaNoise, profile.measurements.detail.sharpestEdgeWidth,
                    ),
                )
                save("0before", EditState())
                result.plans.forEach { plan ->
                    val items = plan.items.joinToString { item ->
                        val values = item.adjustments.map { "${it.key} ${"%.2f".format(it.value)}" } +
                            item.hsl.map { "${it.key} sat ${it.value.saturation}" }
                        "${item.kind}(${"%.2f".format(item.relevance)}: ${values.joinToString()})"
                    }
                    report.appendText("  ${plan.look}: $items\n")
                    val all = Selection(plan.look, plan.items.mapTo(HashSet()) { it.kind })
                    save("${plan.look.ordinal + 1}${plan.look.name.lowercase()}", Composer.compose(EditState(), plan, all))
                }
            }
            Log.i("RecommendationReport", name)
        }
    }

    private companion object {
        const val WIDTH = 900
        const val HEIGHT = 700
    }
}
