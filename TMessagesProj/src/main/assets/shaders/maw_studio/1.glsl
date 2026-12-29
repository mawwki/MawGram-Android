// Sculpted Fan Ribbons
vec3 studioColor(vec2 uv) {
    // Anchor just outside the bottom right in either orientation.
    vec2 pivot = vec2(0.5, -0.5) * u_res / min(u_res.x, u_res.y) + vec2(0.04, -0.04);
    vec2 delta = uv - pivot;
    float rGlobal = length(delta);
    float angle = atan(delta.y, -delta.x);
    float waveScale = smoothstep(0.06, 0.55, rGlobal);
    float edgeAA = 0.018 + 0.016 / max(rGlobal, 0.25);
    mediump vec3 col = u_palette[0];

    // A blade can deflect by at most .207 radians. Only adjacent blades can
    // cover this pixel, including the bevel and the cast shadow.
    float nearest = floor((angle + 0.14) * (13.0 / 1.76) + 0.5);
    for (int i = 0; i < 7; i++) {
        float fi = nearest + float(i) - 3.0;
        if (fi < 0.0 || fi > 13.0) continue;
        float iNorm = fi / 13.0;
        float baseAng = mix(-0.14, 1.62, iNorm);
        float breathe = 0.032 * sin(u_phase + iNorm * TAU);
        float wv = 0.105 * sin(rGlobal * 4.4 - u_phase + iNorm * 5.2)
                 + 0.048 * sin(rGlobal * 8.2 + u_phase - iNorm * 8.6)
                 + 0.022 * cos(rGlobal * 2.4 - u_phase * 2.0 + iNorm * 3.0);
        float halfW = 0.050 + 0.012 * sin(rGlobal * 3.4 - u_phase + iNorm * 4.0);
        float d = (angle - baseAng - breathe - wv * waveScale) / halfW;
        if (d < -1.4 || d > 2.0) continue;

        // Tighter, crisper cast shadow for high perceived sharpness
        float shadow = exp(-max(d + 0.88, 0.0) * 3.8) * smoothstep(-1.40, -0.55, d);
        col *= mix(1.0, u_dark > 0.5 ? 0.10 : 0.68, shadow * 0.94);

        float inside = 1.0 - smoothstep(1.0 - edgeAA, 1.0 + edgeAA, abs(d));

        if (inside > 0.001) {
            float u = clamp(d, -1.0, 1.0);
            float nz = sqrt(max(0.02, 1.0 - u * u));
            float ridge = 0.5 + 0.5 * sin(rGlobal * 5.2 - u_phase + fi * 1.7);
            vec3 Nrm = normalize(vec3(u * 0.88, -0.25 + wv * 2.4, nz));

            vec3 L1 = normalize(vec3(-0.48, 0.62, 0.65));
            vec3 L2 = normalize(vec3(0.70, -0.25, 0.55));
            vec3 V  = vec3(0.0, 0.0, 1.0);

            float diff1 = max(dot(Nrm, L1), 0.0);
            float diff2 = max(dot(Nrm, L2), 0.0);
            float spec1 = pow(max(dot(normalize(L1 + V), Nrm), 0.0), 48.0);
            float spec2 = pow(max(dot(normalize(L2 + V), Nrm), 0.0), 26.0);
            float fres  = pow(1.0 - max(dot(Nrm, V), 0.0), 3.6);

            mediump vec3 base = mix(u_palette[1], u_palette[2], smoothstep(-0.82, 0.42, u));
            base = mix(base, u_palette[3], smoothstep(-0.10, 0.82, diff1) * (0.65 + 0.35 * ridge));

            float ao = smoothstep(-1.02, -0.35, u);
            mediump vec3 lit = base * (0.18 + 1.02 * diff1) * mix(0.20, 1.0, ao);
            lit += u_palette[5] * diff2 * 0.24;
            lit += u_palette[4] * (spec1 * 0.92 + spec2 * 0.26 + fres * 0.36);

            // Crisp hairline bevel highlight along leading edge
            float rimLine = exp(-square((u - 0.90) * 28.0));
            lit += u_palette[4] * rimLine * (u_dark > 0.5 ? 0.82 : 0.48);

            float pivotGlow = smoothstep(0.05, 0.48, rGlobal);
            lit *= mix(0.65, 1.06, pivotGlow);

            col = mix(col, lit, inside);
        }
    }

    float vig = 1.0 - 0.30 * radialFalloff(uv);
    col *= mix(1.0, vig, u_dark > 0.5 ? 0.85 : 0.25);
    return col;
}
