#version 300 es
uniform mat4 cameraTransform;
out vec2 uv;

void main() {
    // One triangle covering the whole viewport.
    vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    gl_Position = vec4(2.0 * corner - 1.0, 0.0, 1.0);
    uv = (cameraTransform * vec4(corner, 0.0, 1.0)).xy;
}
