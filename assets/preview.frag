#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform highp samplerExternalOES cameraImage;
uniform highp sampler2D shaper;
uniform highp sampler3D colorGrid;
uniform bool useShaper;
uniform int edge;
in vec2 uv;
out vec4 pixel;

void main() {
    vec3 color = clamp(texture(cameraImage, uv).rgb, 0.0, 1.0);
    if (useShaper) {
        ivec3 k = ivec3(color * 255.0 + 0.5);
        color = vec3(texelFetch(shaper, ivec2(k.r, 0), 0).r,
                     texelFetch(shaper, ivec2(k.g, 0), 0).g,
                     texelFetch(shaper, ivec2(k.b, 0), 0).b);
    }
    if (edge > 0) {
        // Map the two endpoints to texel centers. The sampler interpolates in 3D.
        vec3 coord = (color * float(edge - 1) + 0.5) / float(edge);
        color = texture(colorGrid, coord).rgb;
    }
    pixel = vec4(clamp(color, 0.0, 1.0), 1.0);
}
