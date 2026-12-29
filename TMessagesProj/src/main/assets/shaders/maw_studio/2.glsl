// Brushed Optical Silk. Compute the height and analytic slope in one pass.
float silkHeight(vec2 p, float ph, out vec2 gradient) {
    vec2 ds = vec2(0.62, 0.78);
    vec2 dt = vec2(-0.78, 0.62);
    float s = dot(p, ds);
    float t = dot(p, dt);
    float a = s * 1.9 + ph;
    float b = s * 3.1 - ph;
    float c = s * 2.4 - ph;
    float d = s * 1.4 - ph;
    float w1 = t * 3.1 + 0.85 * sin(a) + 0.35 * cos(b);
    float w2 = t * 5.8 - 0.65 * cos(c) + 1.2;
    vec2 slope1 = 3.1 * dt + (1.615 * cos(a) - 1.085 * sin(b)) * ds;
    vec2 slope2 = 5.8 * dt + 1.56 * sin(c) * ds;
    gradient = 0.62 * cos(w1) * slope1 + 0.28 * cos(w2) * slope2 - 0.1078 * sin(d) * ds;
    return 0.62 * sin(w1) + 0.28 * sin(w2) + 0.077 * cos(d);
}

vec3 studioColor(vec2 uv) {
    vec2 p = uv * 1.48;

    float s = p.x * 0.64 + p.y * 0.77;
    float t = -p.x * 0.77 + p.y * 0.64;

    float warp = 0.28 * sin(s * 2.2 - u_phase)
                          + 0.14 * cos(s * 3.9 + u_phase)
                          + 0.07 * sin(s * 6.0 - u_phase * 2.0);
    float flowT = t + warp;

    vec2 slope;
    float h0 = silkHeight(p, u_phase, slope);
    vec3 Nrm = normalize(vec3(-slope * 0.42, 1.0));

    float fold1 = exp(-square((flowT + 0.28) * 5.2));
    float fold2 = exp(-square((flowT - 0.05) * 4.0));
    float fold3 = exp(-square((flowT - 0.42) * 5.8));
    float foldEnvelope = clamp(fold1 * 0.88 + fold2 * 1.04 + fold3 * 0.78, 0.0, 1.2);

    // Razor-sharp optical micro-filaments
    float strandCoord = flowT * 108.0 + 4.5 * sin(s * 2.6 - u_phase);
    float m1 = pow(0.5 + 0.5 * sin(strandCoord), 2.8);
    float m2 = pow(0.5 + 0.5 * sin(strandCoord * 1.618 + 2.1 * cos(s * 3.2 + u_phase)), 3.2);
    float m3 = square(square(0.5 + 0.5 * sin(strandCoord * 2.41 + 1.4 * sin(s * 1.8 - u_phase))));
    float filament = clamp(m1 * 0.55 + m2 * 0.35 + m3 * 0.22, 0.0, 1.0);

    vec3 L1 = normalize(vec3(0.42, 0.58, 0.70));
    vec3 L2 = normalize(vec3(-0.62, -0.30, 0.68));
    vec3 V  = vec3(0.0, 0.0, 1.0);
    float diff1 = max(dot(Nrm, L1), 0.0);
    float spec1 = pow(max(dot(normalize(L1 + V), Nrm), 0.0), 34.0);
    float spec2 = pow(max(dot(normalize(L2 + V), Nrm), 0.0), 18.0);

    float shimmer = 0.66 + 0.34 * sin(s * 2.6 - u_phase + flowT * 3.0);

    mediump vec3 col = u_palette[0] * (u_dark > 0.5 ? 0.45 : 1.0);
    mediump vec3 silkBase = mix(u_palette[1], u_palette[2], 0.32 + 0.68 * diff1);
    silkBase = mix(silkBase, u_palette[5], 0.28 * smoothstep(-0.5, 0.6, s));

    float lightMask = foldEnvelope * (0.20 + 0.80 * filament) * shimmer;
    col = mix(col, silkBase, clamp(foldEnvelope * 0.72, 0.0, 1.0));
    col += u_palette[3] * lightMask * (0.48 + 0.72 * spec1);
    col += u_palette[4] * pow(filament, 2.4) * foldEnvelope * (0.42 + 0.85 * spec1) * shimmer;
    col += u_palette[5] * spec2 * foldEnvelope * 0.24;

    float valley = smoothstep(-0.32, 0.42, h0);
    col *= mix(u_dark > 0.5 ? 0.30 : 0.84, 1.08, valley);

    float vig = 1.0 - 0.32 * radialFalloff(uv);
    col *= mix(1.0, vig, u_dark > 0.5 ? 0.88 : 0.2);
    return col;
}
