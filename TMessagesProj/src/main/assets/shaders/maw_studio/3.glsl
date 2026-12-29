// Liquid Titanium Folds. Propagate both coordinate derivatives through each warp.
float metalField(vec2 p, float ph, out vec2 gradient) {
    vec2 a = p.yx * vec2(2.3, 2.1) + u_rotation.xy * 1.4;
    vec2 q = p + 0.28 * vec2(sin(a.x), cos(a.y));
    vec2 dx = vec2(1.0, 0.644 * cos(a.x));
    vec2 dy = vec2(-0.588 * sin(a.y), 1.0);
    vec2 b = q.yx * vec2(3.8, 3.5) + u_rotation.wz * vec2(-1.2, 1.2);
    q += 0.14 * vec2(cos(b.x), sin(b.y));
    vec2 dqx = dx - 0.532 * sin(b.x) * dy;
    vec2 dqy = dy + 0.49 * cos(b.y) * dx;
    vec2 k1 = vec2(2.8, 2.0);
    vec2 k2 = vec2(4.4, -3.1);
    float u = dot(q, k1) + u_rotation.x;
    float v = dot(q, k2) + u_rotation.y * 1.3;
    float r = length(q);
    float w = r * 2.6 - ph;
    vec2 slope = 0.52 * cos(u) * k1 - 0.28 * sin(v) * k2 + 0.572 * cos(w) * q / max(r, 0.0001);
    gradient = slope.x * dqx + slope.y * dqy;
    return sin(u) * 0.52 + cos(v) * 0.28 + sin(w) * 0.22;
}

vec3 studioColor(vec2 uv) {
    vec2 gradient;
    float h0 = metalField(uv * 1.55, u_phase, gradient);
    vec3 Nrm = normalize(vec3(-gradient * 0.46, 1.0));
    vec3 V = vec3(0.0, 0.0, 1.0);
    vec3 R = reflect(-V, Nrm);

    // Sharp anodized studio softbox reflections
    float softbox1 = smoothstep(0.62, 0.89, dot(R, normalize(vec3(-0.45, 0.65, 0.60))));
    float softbox2 = smoothstep(0.68, 0.94, dot(R, normalize(vec3(0.72, -0.35, 0.55))));
    float horizonStrip = exp(-square((R.y - 0.12 * sin(R.x * 2.5 + u_phase)) * 14.0));
    float fres = pow(1.0 - max(dot(Nrm, V), 0.0), 3.6);

    mediump vec3 col = mix(u_palette[0], u_palette[1], smoothstep(-0.85, 0.85, h0));
    col = mix(col, u_palette[2], smoothstep(-0.15, 0.80, Nrm.y * 0.6 + 0.5) * 0.72);
    col += u_palette[3] * softbox1 * 0.88;
    col += u_palette[4] * pow(softbox1, 3.8) * 0.92;
    col += u_palette[5] * softbox2 * 0.64;
    col += u_palette[4] * horizonStrip * 0.72;
    col += u_palette[3] * fres * 0.58;

    float trough = smoothstep(-0.82, -0.02, R.y);
    col *= mix(u_dark > 0.5 ? 0.28 : 0.82, 1.08, trough);
    return col;
}
