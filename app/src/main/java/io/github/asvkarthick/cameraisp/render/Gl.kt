package io.github.asvkarthick.cameraisp.render

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Small OpenGL ES helpers. Call them on the GL thread only. */
object Gl {
    private const val POSITION = 0

    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        position(0)
    }

    fun program(vertexSource: String, fragmentSource: String): Int {
        val vertex = shader(GL_VERTEX_SHADER, vertexSource)
        val fragment = shader(GL_FRAGMENT_SHADER, fragmentSource)
        val program = glCreateProgram()
        glAttachShader(program, vertex)
        glAttachShader(program, fragment)
        glBindAttribLocation(program, POSITION, "aPosition")
        glLinkProgram(program)
        glDeleteShader(vertex)
        glDeleteShader(fragment)
        val ok = IntArray(1)
        glGetProgramiv(program, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "Program link failed: ${glGetProgramInfoLog(program)}" }
        return program
    }

    private fun shader(type: Int, source: String): Int {
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        val ok = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "Shader compile failed: ${glGetShaderInfoLog(shader)}" }
        return shader
    }

    fun texture(target: Int): Int {
        val id = IntArray(1)
        glGenTextures(1, id, 0)
        glBindTexture(target, id[0])
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return id[0]
    }

    /** Draws the current program over the whole viewport. */
    fun drawQuad() {
        glEnableVertexAttribArray(POSITION)
        glVertexAttribPointer(POSITION, 2, GL_FLOAT, false, 0, quad)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }
}

/** An RGBA8 texture that can be rendered into. */
class RenderTarget(val width: Int, val height: Int) {
    val texture = Gl.texture(GL_TEXTURE_2D)
    private val framebuffer = IntArray(1)

    init {
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height)
        glGenFramebuffers(1, framebuffer, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
        val status = glCheckFramebufferStatus(GL_FRAMEBUFFER)
        check(status == GL_FRAMEBUFFER_COMPLETE) { "Framebuffer ${width}x$height incomplete: $status" }
    }

    fun bind() {
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer[0])
        glViewport(0, 0, width, height)
    }

    fun delete() {
        glDeleteFramebuffers(1, framebuffer, 0)
        glDeleteTextures(1, intArrayOf(texture), 0)
    }
}
