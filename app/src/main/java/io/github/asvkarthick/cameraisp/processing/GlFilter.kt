package io.github.asvkarthick.cameraisp.processing

/**
 * One GPU image processing step: a GLSL ES 3.00 fragment shader that runs for every pixel.
 *
 * Inputs provided by the renderer:
 *   uniform sampler2D uTexture;    previous step, upright RGB, gamma-encoded, same size as the output
 *   uniform vec2      uTexelSize;  size of one pixel in texture coordinates
 *   in vec2           vTexCoord;   position of the current pixel
 *
 * Keep one instance per filter: the compiled program is cached by instance.
 */
abstract class GlFilter(val label: String) {
    abstract val fragmentShader: String

    /** Set your own uniforms here. Runs on the GL thread with [program] in use. */
    open fun setUniforms(program: Int) {}
}
