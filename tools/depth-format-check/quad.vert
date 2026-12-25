#version 450
layout(push_constant) uniform P { vec4 box; vec4 colour; float z; };
layout(location = 0) out vec4 c;
void main() {
    c = colour;
    gl_Position = vec4(mix(box.xy, box.zw, vec2(gl_VertexIndex & 1, gl_VertexIndex >> 1)), z, 1);
}
