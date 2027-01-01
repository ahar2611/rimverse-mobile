#version 450
// For shadercures_test.c: powers of one to four numbers, and one in 16-bit floats that must stay as it is.
#extension GL_EXT_shader_explicit_arithmetic_types_float16 : require
layout(location = 0) in vec4 a;
layout(location = 1) in vec3 b;
layout(location = 0) out vec4 color;
vec3 glow(vec3 v) { return v.x > 0.5 ? pow(v, vec3(2.2)) : v; }
void main() {
    float one = pow(a.x, 1.5);
    vec2 two = pow(a.xy, vec2(0.8, 15.0));
    vec4 four = pow(a, b.xyzz);
    float16_t half_ = pow(float16_t(a.w), float16_t(1.5));
    color = vec4(one) + two.xyxy + four + vec4(glow(b), float(half_));
}
