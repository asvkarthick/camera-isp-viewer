package io.github.asvkarthick.cameraisp.render

object Shaders {
    /** Camera pass. GLSL ES 1.00, because external textures are supported there on every device. */
    const val CAMERA_VERTEX = """#version 100
attribute vec2 aPosition;
uniform mat4 uTexMatrix;
varying highp vec2 vTexCoord;
void main() {
    vTexCoord = (uTexMatrix * vec4(aPosition * 0.5 + 0.5, 0.0, 1.0)).xy;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

    const val CAMERA_FRAGMENT = """#version 100
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform samplerExternalOES uTexture;
varying highp vec2 vTexCoord;
void main() {
    gl_FragColor = vec4(texture2D(uTexture, vTexCoord).rgb, 1.0);
}
"""

    /** Vertex shader shared by all filters. */
    const val FILTER_VERTEX = """#version 300 es
in vec2 aPosition;
out highp vec2 vTexCoord;
void main() {
    vTexCoord = aPosition * 0.5 + 0.5;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

    const val COPY_FRAGMENT = """#version 300 es
precision highp float;
uniform sampler2D uTexture;
in highp vec2 vTexCoord;
out vec4 fragColor;
void main() {
    fragColor = texture(uTexture, vTexCoord);
}
"""
}
