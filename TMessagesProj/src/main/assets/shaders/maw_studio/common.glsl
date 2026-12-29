// Shared by the Android RuntimeShader and OpenGL ES 2.0 wallpaper renderers.
uniform vec2 u_res;
uniform float u_phase;
uniform float u_dark;
uniform mediump vec3 u_palette[6];
uniform vec4 u_rotation;

float radialFalloff(vec2 uv) {
    vec2 extent = u_res / min(u_res.x, u_res.y);
    return dot(uv, uv) * (2.0 / dot(extent, extent));
}

const float PI = 3.14159265359;
const float TAU = 6.28318530718;

float square(float x) {
    return x * x;
}

mediump vec3 aces(mediump vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

mediump vec3 finalizeColor(mediump vec3 col, vec2 frag) {
    if (u_dark > 0.5) {
        col = aces(col * 1.16);
    } else {
        col = mix(col, aces(col * 1.10), 0.35);
    }
    vec3 p = fract(frag.xyx * 0.1031);
    p += dot(p, p.yzx + 33.33);
    float dither = (fract((p.x + p.y) * p.z) - 0.5) / 255.0;
    return clamp(col + dither, 0.0, 1.0);
}
