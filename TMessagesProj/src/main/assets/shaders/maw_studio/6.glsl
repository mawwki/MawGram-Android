// Ethereal Chromatic Silk
vec2 curlWarp(vec2 p, float ph, vec2 c) {
    vec2 q = p;
    q += 0.34 * vec2(sin(p.y * 2.2 + c.x * 1.5), cos(p.x * 2.0 + c.y * 1.5));
    q += 0.18 * vec2(cos(q.y * 3.7 - c.y * 1.8), sin(q.x * 3.4 + c.x * 1.8));
    q += 0.08 * vec2(sin(q.y * 6.2 + q.x * 2.5 + ph), cos(q.x * 5.8 - q.y * 2.2 - ph));
    return q;
}

vec3 studioColor(vec2 uv) {
    vec2 p = uv * 1.22;

    vec2 w1 = curlWarp(p * 1.05, u_phase, u_rotation.xy);
    vec2 w2 = curlWarp(p * 1.35 + vec2(0.4, -0.3), -u_phase, vec2(u_rotation.x, -u_rotation.y));

    float v1 = 0.5 + 0.5 * sin(w1.x * 3.4 + w1.y * 2.6);
    float v2 = 0.5 + 0.5 * cos(w2.x * 4.1 - w2.y * 3.2);

    // Sharp sculptural silk crests & razor-thin satin ridges
    float crest = max(0.0, sin(v1 * PI));
    float crest1 = square(square(crest)) * square(crest) * crest;
    float crest2 = square(square(square(max(0.0, sin(v2 * PI)))));
    float fineFold = exp(-square(abs(sin(w1.x * 5.2 + w2.y * 4.4)) * 9.0));

    mediump vec3 col = mix(u_palette[0], u_palette[1], smoothstep(0.18, 0.82, v1));
    col = mix(col, u_palette[2], crest1 * 0.78);
    col = mix(col, u_palette[5], crest2 * 0.48);
    col += u_palette[3] * (crest1 * crest2 * 1.05 + fineFold * 0.42);
    col += u_palette[4] * pow(crest1 * fineFold, 1.6) * (u_dark > 0.5 ? 1.05 : 0.48);

    float pocket = smoothstep(0.08, 0.62, v1 * 0.65 + v2 * 0.35);
    col *= mix(u_dark > 0.5 ? 0.28 : 0.84, 1.10, pocket);
    return col;
}
