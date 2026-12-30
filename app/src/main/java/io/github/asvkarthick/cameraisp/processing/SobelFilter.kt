package io.github.asvkarthick.cameraisp.processing

/** Edge strength from a 3x3 Sobel operator on luma. Serves as the template for new GPU filters. */
class SobelFilter : GlFilter("Edges (Sobel)") {
    override val fragmentShader = """#version 300 es
precision highp float;
uniform sampler2D uTexture;
uniform vec2 uTexelSize;
in highp vec2 vTexCoord;
out vec4 fragColor;

float luma(float dx, float dy) {
    vec3 rgb = texture(uTexture, vTexCoord + vec2(dx, dy) * uTexelSize).rgb;
    return dot(rgb, vec3(0.299, 0.587, 0.114));
}

void main() {
    float tl = luma(-1.0,  1.0), t = luma(0.0,  1.0), tr = luma(1.0,  1.0);
    float l  = luma(-1.0,  0.0),                      r  = luma(1.0,  0.0);
    float bl = luma(-1.0, -1.0), b = luma(0.0, -1.0), br = luma(1.0, -1.0);
    float gx = (tr + 2.0 * r + br) - (tl + 2.0 * l + bl);
    float gy = (tl + 2.0 * t + tr) - (bl + 2.0 * b + br);
    fragColor = vec4(vec3(length(vec2(gx, gy))), 1.0);
}
"""
}
