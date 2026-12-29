// Crystal Lens Caustics
float causticLayer(vec2 p, float ph, float scale) {
    vec2 q = p * scale;
    float v = 0.0;
    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float a = fi * 1.5707 + 0.45;
        mat2 m = mat2(cos(a), -sin(a), sin(a), cos(a));
        vec2 r = m * q;
        float w = sin(r.x * 2.1 + sin(r.y * 1.7 + ph + fi * 1.4))
                        + cos(r.y * 2.3 - cos(r.x * 1.6 - ph + fi * 1.9));
        // Sharp crystal filament ridge
        v += exp(-abs(w) * 6.8);
        q = r * 1.18 + vec2(0.35, -0.22);
    }
    return v * 0.56;
}

vec3 studioColor(vec2 uv) {
    vec2 p = uv;

    float r2 = dot(p, p);
    vec2 lp = p * (1.0 + 0.22 * r2);

    // Tight chromatic dispersion (looks like real glass prism, not blurry halo)
    vec2 disp = normalize(p + vec2(1e-4)) * (0.005 + 0.009 * r2);
    float cR = u_dark > 0.5 ? causticLayer(lp + disp, u_phase, 1.62) : 0.0;
    float cG = causticLayer(lp,        u_phase, 1.62);
    float cB = u_dark > 0.5 ? causticLayer(lp - disp, u_phase, 1.62) : 0.0;

    float softPool = causticLayer(lp * 0.72 + vec2(0.15, -0.1), u_phase, 1.1);

    mediump vec3 col = mix(u_palette[0], u_palette[1], 0.28 + 0.52 * clamp(softPool * 0.75, 0.0, 1.0));
    mediump vec3 causticRGB = vec3(cR, cG, cB);
    mediump vec3 tinted = mix(u_palette[2], u_palette[3], clamp(cG, 0.0, 1.0));

    if (u_dark > 0.5) {
        col += tinted * causticRGB * 0.92;
        col += u_palette[4] * pow(max(cG, 0.0), 2.1) * 1.05;
        col += u_palette[5] * max(cR - cB, 0.0) * 0.55;
    } else {
        col = mix(col, tinted, clamp(cG * 0.62, 0.0, 0.70));
        col += u_palette[4] * square(max(cG, 0.0)) * 0.52;
    }

    float vig = 1.0 - 0.34 * radialFalloff(uv);
    col *= mix(1.0, vig, u_dark > 0.5 ? 0.9 : 0.2);
    return col;
}
