// Powers of 0 and their neighbours, worked out by the chip and read back. Our own test, for both kinds of shader.
// WAY 0: pow() with fixed and with given exponents. 1: the same again, the app's cure is put in at run time. 2 and 3: the steps a driver may take instead.
#version 450
#ifdef PIXEL
layout(set = 0, binding = 0, std140) uniform U { vec4 v[16]; } u;
layout(location = 0) out vec4 o;
#define X u.v[int(gl_FragCoord.x)]
#else
layout(local_size_x = 1) in;
layout(set = 0, binding = 0, std140) uniform U { vec4 v[16]; } u;
layout(set = 0, binding = 1, std430) buffer R { vec4 r[16]; } res;
#define X u.v[gl_GlobalInvocationID.x]
#endif
void main() {
    vec4 i = X; float x = i.x, c = clamp(i.x, 0.0, 1.0); vec4 a;
#if WAY <= 1
    a = vec4(pow(c, 0.8), pow(c, 1.5), pow(c, 15.0), pow(x, i.y));
#elif WAY == 2
    a = vec4(log2(c), exp2(1.5 * log2(c)), inversesqrt(c), c * c * inversesqrt(c));
#else
    a = vec4(sqrt(c), c * sqrt(c), pow(vec3(c, c, 1.0), vec3(1.5)).y, max(dot(vec3(c, 0.0, 0.0), vec3(1.0, 1.0, 1.0)), 0.0));
#endif
#ifdef PIXEL
    o = a;
#else
    res.r[gl_GlobalInvocationID.x] = a;
#endif
}
