package com.smartphotoeditor.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Original line icons on a 24 grid with one stroke weight; no icon library needed. */
object AppIcons {
    val Enhance = icon("Enhance", "M10,4l1.8,5.2L17,11l-5.2,1.8L10,18l-1.8,-5.2L3,11l5.2,-1.8Z M18,3v5 M15.5,5.5h5 M18,16v4 M16,18h4")
    val Grade = icon("Grade", "M12,3a9,9 0,1 0,0.1 0Z M12,3V21 M12,8H19.5 M12,12H21 M12,16H19.5")
    val Analyze = icon("Analyze", "M4,20H20 M6,20V13 M10,20V5 M14,20V10 M18,20V15")
    val Edit = icon("Edit", "M4,20l1,-4L16,5a2.1,2.1 0,0 1,3 3L8,19Z M14,7l3,3")
    val Photo = icon("Photo", "M4,5H20V19H4Z M4,16l5,-5l5,5l2,-2l4,4 M15.5,9v0.1")
    val Back = icon("Back", "M19,12H5 M11,6l-6,6l6,6")
    val Undo = icon("Undo", "M9,8H15a5,5 0,0 1,0 10H9 M9,4L5,8l4,4")
    val Redo = icon("Redo", "M15,8H9a5,5 0,0 0,0 10H15 M15,4l4,4l-4,4")
    val Compare = icon("Compare", "M4,5H20V19H4Z M12,3V21 M7,9v6")
    val More = icon("More", "M12,5.5v0.1 M12,12v0.1 M12,18.5v0.1", width = 2.6f)
    val Plus = icon("Plus", "M12,5V19 M5,12H19")
    val Settings = icon("Settings", "M4,7H13 M17,7H20 M4,17H7 M11,17H20 M15,4.8a2.2,2.2 0,1 0,0.1 0Z M9,14.8a2.2,2.2 0,1 0,0.1 0Z")
    val Crop = icon("Crop", "M7,3V17H21 M3,7H17V21")
    val Light = icon("Light", "M12,8a4,4 0,1 0,0.1 0Z M12,2.5V5 M12,19v2.5 M2.5,12H5 M19,12h2.5 M5.3,5.3L7,7 M17,17l1.7,1.7 M5.3,18.7L7,17 M17,7l1.7,-1.7")
    val Color = icon("Color", "M12,3.5C12,3.5 5.5,10.5 5.5,14.5a6.5,6.5 0,0 0,13 0C18.500,10.5 12,3.5 12,3.5Z")
    val Effects = icon("Effects", "M12,3a9,9 0,1 0,0.1 0Z M12,8a4,4 0,1 0,0.1 0Z")
    val Detail = icon("Detail", "M12,4L21,19H3Z M12,10v9")
    val Curve = icon("Curve", "M4,4V20H20 M4,20C13,20 11,5 20,5")
    val Mix = icon("Mix", "M12,4a5,5 0,1 0,0.1 0Z M8,11a5,5 0,1 0,0.1 0Z M16,11a5,5 0,1 0,0.1 0Z")
    val Rotate = icon("Rotate", "M4,11H15V20H4Z M9,6.5C15,3 20,6 19.500,12 M16.5,9.5L19.500,12.5L22,9")
    val FlipHorizontal = icon("FlipHorizontal", "M12,3V21 M9,7L3,17H9Z M15,7L21,17H15Z")
    val FlipVertical = icon("FlipVertical", "M3,12H21 M7,9L17,3V9Z M7,15L17,21V15Z")
    val Reset = icon("Reset", "M5,12a7,7 0,1 0,2.2 -5.1 M5,3.500V8H9.500")

    val Export = icon("Export", "M12,15V3 M7,8l5,-5l5,5 M5,14v6H19V14")
    val Creative = icon("Creative", "M4,9H20V20H4Z M4,9L5,4.5L20,6.500L20,9 M9,5.2L11,9 M14,5.8L16,9")
    val Info = icon("Info", "M12,3a9,9 0,1 0,0.1 0Z M12,11v6 M12,7.5v0.1")
    val Close = icon("Close", "M6,6L18,18 M18,6L6,18")
    val Check = icon("Check", "M5,13l4,4L19,7")

    private fun icon(name: String, path: String, width: Float = 1.7f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(androidx.compose.ui.graphics.Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}
