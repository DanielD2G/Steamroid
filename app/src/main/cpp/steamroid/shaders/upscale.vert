#version 450

// The rectangle that every pass draws. The push constants start the same way in all the fragment shaders.

layout(push_constant) uniform PC {
    vec4 ndc; // (x0, y0, x1, y1) destination rect in NDC
} pc;

layout(location = 0) out vec2 fragTexCoord;

void main() {
    int xi = (gl_VertexIndex >> 1) & 1;
    int yi = gl_VertexIndex & 1;
    float x = xi == 1 ? pc.ndc.z : pc.ndc.x;
    float y = yi == 1 ? pc.ndc.w : pc.ndc.y;
    gl_Position = vec4(x, y, 0.0, 1.0);
    fragTexCoord = vec2(float(xi), float(yi));
}
