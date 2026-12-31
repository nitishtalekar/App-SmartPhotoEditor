package com.smartphotoeditor.model

import java.time.LocalDate
import java.util.Locale
import kotlinx.serialization.Serializable

/** A family of creative effects: one option in the Creative panel, its styles shown under it. */
enum class CreativeGroup(val label: String) {
    SUBTITLES("Subtitles"), POSTERS("Posters"), PRINTS("Prints"), COLLECTIBLES("Collectibles"),
    LIGHT("Light"), FILM("Film"), SCREENS("Screens"),
}

/** One editable line of an effect, with what it says until the user types over it. */
data class CreativeField(val label: String, val default: (LocalDate) -> String)

private fun field(label: String, default: String) = CreativeField(label) { default }
private fun dated(label: String, pattern: String) = CreativeField(label) {
    java.time.format.DateTimeFormatter.ofPattern(pattern, Locale.US).format(it).uppercase(Locale.US)
}

private val LINE = field("Line", "We never did find the other shore.")

/**
 * [amountLabel] names what the slider does, or is null when there is nothing to vary. Stored by
 * name in saved edits, so renaming one needs a migration.
 */
enum class CreativeStyle(
    val group: CreativeGroup,
    val label: String,
    val fields: List<CreativeField>,
    val amountLabel: String?,
    val defaultAmount: Float = 0.5f,
) {
    SUBTITLE_CLASSIC(CreativeGroup.SUBTITLES, "Classic", listOf(LINE), "Size"),
    SUBTITLE_YELLOW(CreativeGroup.SUBTITLES, "Yellow", listOf(LINE), "Size"),
    SUBTITLE_BOXED(CreativeGroup.SUBTITLES, "Boxed", listOf(LINE), "Size"),
    SUBTITLE_SPEAKERS(
        CreativeGroup.SUBTITLES, "Two speakers",
        listOf(field("First speaker", "Are we lost?"), field("Second speaker", "Only a little.")), "Size",
    ),
    SUBTITLE_SOUND(
        CreativeGroup.SUBTITLES, "Sound cue", listOf(field("Sound", "[water lapping]"), LINE), "Size",
    ),
    SUBTITLE_CENTRE(
        CreativeGroup.SUBTITLES, "Big centre",
        listOf(field("Small line", "CHAPTER ONE"), field("Title", "The other shore")), "Shade",
    ),
    POSTER_EPIC(
        CreativeGroup.POSTERS, "Epic",
        listOf(field("Title", "Still Water"), field("Tagline", "A summer you keep"), field("Release", "In theatres this winter")),
        "Shade", 0.6f,
    ),
    POSTER_INDIE(
        CreativeGroup.POSTERS, "Indie minimal",
        listOf(field("Title", "still water"), field("Byline", "a film by you")), null,
    ),
    POSTER_RETRO(
        CreativeGroup.POSTERS, "70s retro",
        listOf(field("Title", "Sunday River"), field("Starring", "Starring you and the weather")), "Fade", 0.6f,
    ),
    POSTER_MAGAZINE(
        CreativeGroup.POSTERS, "Magazine cover",
        listOf(
            field("Masthead", "Wander"), field("Headline", "The quiet issue"),
            field("Second headline", "48 hours off the grid"), dated("Issue", "MMMM yyyy"),
        ),
        null,
    ),
    PHOTO_BOOTH(CreativeGroup.PRINTS, "Photo booth", listOf(dated("Caption", "dd · MM · yyyy")), "Black and white", 1f),
    FILM_STRIP(CreativeGroup.PRINTS, "Film strip", listOf(field("Edge print", "CURVEWISE 400   ▸ 24A")), null),
    THREE_SHOT(
        CreativeGroup.PRINTS, "Three-shot",
        listOf(field("Wide", "I woke up."), field("Medium", "I looked around."), field("Close", "I went back to bed.")), "Size",
    ),
    POSTAGE_STAMP(
        CreativeGroup.COLLECTIBLES, "Postage stamp",
        listOf(field("Place", "Somewhere"), field("Value", "25¢"), dated("Postmark", "dd MMM yyyy")), "Fade", 0.6f,
    ),
    ALBUM_COVER(
        CreativeGroup.COLLECTIBLES, "Album cover",
        listOf(field("Title", "Quiet Hours"), field("Side", "side A")), "Record", 0.6f,
    ),
    LIGHT_LEAK(CreativeGroup.LIGHT, "Light leak", emptyList(), "Strength", 0.65f),
    DISPOSABLE(CreativeGroup.FILM, "Disposable camera", listOf(dated("Date stamp", "''yy MM dd")), "Strength", 0.65f),
    CYANOTYPE(CreativeGroup.FILM, "Cyanotype", emptyList(), "Strength", 1f),
    GLASSES_3D(CreativeGroup.FILM, "3D glasses", emptyList(), "Depth", 0.6f),
    VHS(CreativeGroup.SCREENS, "VHS tape", listOf(dated("Timestamp", "MMM dd yyyy")), "Strength", 0.7f);

    fun defaultLines(today: LocalDate): List<String> = fields.map { it.default(today) }

    companion object {
        fun of(group: CreativeGroup): List<CreativeStyle> = entries.filter { it.group == group }
    }
}

/** The effect on a photo: drawn over the finished picture, keeping its size. */
@Serializable
data class Creative(
    val style: CreativeStyle,
    /** One per [CreativeStyle.fields]. */
    val lines: List<String> = emptyList(),
    /** 0..1; what it changes depends on the style. */
    val amount: Float = style.defaultAmount,
) {
    fun line(index: Int): String = lines.getOrNull(index).orEmpty()

    fun withLine(index: Int, text: String): Creative =
        copy(lines = List(style.fields.size) { if (it == index) text.take(MAX_LINE) else line(it) })

    /** Another style, keeping the words where the new one has the same field. */
    fun restyled(next: CreativeStyle, today: LocalDate): Creative {
        val lines = next.fields.map { wanted ->
            val at = style.fields.indexOfFirst { it === wanted }
            if (at >= 0) line(at) else wanted.default(today)
        }
        return Creative(next, lines)
    }

    companion object {
        const val MAX_LINE = 90
    }
}
