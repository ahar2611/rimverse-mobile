#version 450
// For shadercures_test.c: columns and whole matrices out of a row-major uniform block, the way a sky's shader reads
// the camera, next to the kinds that must stay as they are.
layout(row_major, set = 0, binding = 1) uniform Frame { vec4 time; mat4 camera; mat4x3 lamp; layout(column_major) mat4 other; } frame;
layout(row_major, set = 0, binding = 0) uniform View { mat4 project; } view;
layout(row_major, push_constant) uniform Object { mat4 place; } object;
layout(location = 0) in vec3 position;
layout(location = 0) out vec4 color;
void main() {
    mat4 camera = frame.camera;
    vec3 moved = (object.place * vec4(position, 1.0)).xyz - frame.camera[3].xyz * mat3(camera);
    gl_Position = view.project * vec4(moved, 1.0);
    color = vec4(frame.lamp[2], frame.camera[1][2]) + view.project[3] + frame.other[2] + frame.time;
}
