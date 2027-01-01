// Velvet Glass Contours. Differentiate each gaussian once, sharing its exponential.
float topoField(vec2 p, float ph, out vec2 gradient) {
    vec2 o1 = u_rotation.xy * vec2(0.32, 0.24);
    vec2 o2 = u_rotation.yx * vec2(0.28, -0.30);
    vec2 d1 = p - o1 - vec2(-0.22, 0.14);
    vec2 d2 = p - o2 - vec2(0.28, -0.16);
    vec2 d3 = p + o1 * 0.8 - vec2(0.05, 0.22);
    float f1 = 1.15 * exp(-dot(d1, d1) * 2.3);
    float f2 = 1.05 * exp(-dot(d2, d2) * 2.0);
    float f3 = -0.65 * exp(-dot(d3, d3) * 2.8);
    float a = p.y * 2.2 + ph;
    float b = p.x * 1.8 - ph;
    float u = p.x * 2.6 + cos(a);
    float v = p.y * 2.1 - sin(b);
    gradient = -4.6 * f1 * d1 - 4.0 * f2 * d2 - 5.6 * f3 * d3
             + 0.24 * (cos(u) * cos(v) * vec2(2.6, -2.2 * sin(a))
                     - sin(u) * sin(v) * vec2(-1.8 * cos(b), 2.1));
    return f1 + f2 + f3 + 0.24 * sin(u) * cos(v);
}

vec3 studioColor(vec2 uv) {
    vec2 grad;
    float h = topoField(uv * 1.50, u_phase, grad);
    float gradLen = max(length(grad), 0.08);
    vec3 Nrm = normalize(vec3(-grad * 0.48, 1.0));

    float bands = 11.0;
    float bandCoord = h * bands;
    float bandId = floor(bandCoord);
    float bandFrac = fract(bandCoord);

    // Integrate the hairline over the actual raster footprint. Its analytic
    // gradient works on both AGSL and ES2 (which cannot assume OES derivatives).
    // Preserve integrated light as the buffer changes size, rather than widening
    // an undersampled line at full peak brightness.
    float lineWidth = gradLen * bands * 0.0046 + 0.012;
    float footprint = (abs(grad.x) + abs(grad.y)) * (bands * 1.50 / min(u_res.x, u_res.y));
    float filteredWidth = sqrt(lineWidth * lineWidth + 0.75 * footprint * footprint);
    float distToEdge = min(bandFrac, 1.0 - bandFrac) / filteredWidth;
    float contourLine = exp(-distToEdge * distToEdge * 4.5) * (lineWidth / filteredWidth);
    float terraceShade = smoothstep(0.0, 0.14, bandFrac) * (1.0 - 0.28 * smoothstep(0.82, 1.0, bandFrac));

    vec3 L = normalize(vec3(-0.5, 0.65, 0.7));
    float diff = max(dot(Nrm, L), 0.0);
    float elevNorm = clamp((bandId / bands) * 0.75 + 0.32, 0.0, 1.0);

    mediump vec3 col = mix(u_palette[0], u_palette[1], elevNorm * 0.85);
    col = mix(col, u_palette[2], elevNorm * diff * 0.72);
    col *= mix(0.80, 1.10, terraceShade);

    mediump vec3 rimCol = mix(u_palette[3], u_palette[4], elevNorm);
    if (u_dark > 0.5) {
        col += rimCol * contourLine * (0.42 + 0.52 * elevNorm);
    } else {
        col = mix(col, u_palette[4], contourLine * 0.58);
    }
    return col;
}
