package com.smartphotoeditor.model

enum class ImageFormat(val label: String, val extension: String, val mimeType: String) {
    JPEG("JPEG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png"),
}

enum class MetadataPolicy(val label: String) {
    KEEP_WITHOUT_LOCATION("Keep, remove location"),
    KEEP_ALL("Keep all"),
    REMOVE_ALL("Remove all"),
}

/** [longEdge] null exports at original resolution. */
data class ExportSpec(
    val format: ImageFormat = ImageFormat.JPEG,
    val jpegQuality: Int = 92,
    val longEdge: Int? = null,
    val metadata: MetadataPolicy = MetadataPolicy.KEEP_WITHOUT_LOCATION,
    val fileName: String = "photo",
)

object FileNames {
    private val illegal = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    fun sanitize(name: String, fallback: String = "photo"): String =
        name.replace(illegal, "_").trim().trim('.').take(100).ifBlank { fallback }
}
