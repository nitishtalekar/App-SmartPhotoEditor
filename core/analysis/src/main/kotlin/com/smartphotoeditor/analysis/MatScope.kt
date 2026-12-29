package com.smartphotoeditor.analysis

import org.opencv.core.CvType
import org.opencv.core.Mat

/** Releases native matrices together; the garbage collector does not see their size. */
internal class MatScope : AutoCloseable {
    private val mats = ArrayList<Mat>()

    fun <T : Mat> add(mat: T): T = mat.also { mats += it }
    fun mat(): Mat = add(Mat())

    override fun close() = mats.forEach { it.release() }
}

internal fun Mat.bytes(): ByteArray = ByteArray((total() * channels()).toInt()).also { get(0, 0, it) }

internal fun Mat.floats(): FloatArray {
    require(CvType.depth(type()) == CvType.CV_32F)
    return FloatArray((total() * channels()).toInt()).also { get(0, 0, it) }
}

internal fun ByteArray.level(index: Int): Int = this[index].toInt() and 255
