package com.smartphotoeditor.render

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object Gl {
    fun check(stage: String) {
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR) { "OpenGL error 0x${error.toString(16)} at $stage" }
    }

    fun createTexture(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    /**
     * A [size] cube of RGB triples as a 2D strip of blue slices: x is red + blue * size, y is
     * green. A real 3D float texture read back as zero on the emulator's GPU.
     */
    fun cubeTexture(size: Int, rgb: FloatArray): Int {
        val rgba = FloatArray(size * size * size * 4)
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val from = ((b * size + g) * size + r) * 3
            val to = ((g * size + b) * size + r) * 4
            rgb.copyInto(rgba, to, from, from + 3)
            rgba[to + 3] = 1f
        }
        val id = createTexture()
        val buffer = directBuffer(rgba.size * 4).asFloatBuffer().put(rgba).apply { position(0) }
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, size * size, size, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, buffer,
        )
        check("lut")
        return id
    }

    fun textureFrom(bitmap: Bitmap): Int = createTexture().also {
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        check("upload")
    }

    fun deleteTexture(id: Int) {
        if (id != 0) GLES30.glDeleteTextures(1, intArrayOf(id), 0)
    }

    fun directBuffer(bytes: Int): ByteBuffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
}

/** A texture with its framebuffer, reallocated only when the requested size changes. */
internal class RenderTarget(private val internalFormat: Int) {
    var texture = 0
        private set
    private var framebuffer = 0
    var width = 0
        private set
    var height = 0
        private set

    fun bind(w: Int, h: Int) {
        if (w != width || h != height) {
            release()
            texture = Gl.createTexture()
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, internalFormat, w, h)
            val ids = IntArray(1)
            GLES30.glGenFramebuffers(1, ids, 0)
            framebuffer = ids[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0,
            )
            check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) {
                "Framebuffer incomplete at ${w}x$h"
            }
            width = w
            height = h
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glViewport(0, 0, w, h)
    }

    fun release() {
        if (framebuffer != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        Gl.deleteTexture(texture)
        framebuffer = 0
        texture = 0
        width = 0
        height = 0
    }
}

internal class Program(vertex: String, fragment: String) {
    private val id: Int = GLES30.glCreateProgram()
    private val locations = HashMap<String, Int>()

    init {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragment)
        GLES30.glAttachShader(id, vs)
        GLES30.glAttachShader(id, fs)
        GLES30.glLinkProgram(id)
        val status = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "Shader link failed: ${GLES30.glGetProgramInfoLog(id)}" }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "Shader compile failed: ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }

    fun use() = GLES30.glUseProgram(id)

    private fun location(name: String) = locations.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }

    fun texture(name: String, unit: Int, texture: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(location(name), unit)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    fun float(name: String, v: Float) = GLES30.glUniform1f(location(name), v)
    fun vec2(name: String, x: Float, y: Float) = GLES30.glUniform2f(location(name), x, y)
    fun vec3(name: String, x: Float, y: Float, z: Float) = GLES30.glUniform3f(location(name), x, y, z)
    fun vec4(name: String, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(location(name), x, y, z, w)
    fun vec3Array(name: String, values: FloatArray) = GLES30.glUniform3fv(location(name), values.size / 3, values, 0)
    fun mat3(name: String, values: FloatArray) = GLES30.glUniformMatrix3fv(location(name), 1, false, values, 0)

    fun release() = GLES30.glDeleteProgram(id)
}
