// GWO adaptation of the supplied masks and parameters; not a recovered Unreal node graph.
uniform sampler2D GwoSurfaceMask;
uniform sampler2D GwoSurfaceLayer1;
uniform sampler2D GwoSurfaceLayer2;
layout(std140) uniform GwoSurface {
    int GwoSurfaceMode;
    vec4 GwoSurfaceTiming;  // flow, scan and sparkle fractional cycles; parallax distance
    vec4 GwoSurfaceScreen;  // layer0/1/2 tiling; overall strength
    vec4 GwoSurfaceSparkle; // tiling, depth, strength, scan width
    vec4 GwoSurfaceEnergy; // pattern/line strength, pattern/line power
    vec4 GwoSurfaceEdge;   // energy width, edge softness
    vec4 GwoSurfaceTint;
};

vec2 gwoSurfaceParallax(vec2 uv, vec3 position) {
    vec3 dx = dFdx(position), dy = dFdy(position);
    vec2 ux = dFdx(uv), uy = dFdy(uv);
    vec3 t = dx * uy.y - dy * ux.y, b = dy * ux.x - dx * uy.x;
    vec3 n = cross(dx, dy);
    if (dot(t,t) < 1e-12 || dot(b,b) < 1e-12 || dot(n,n) < 1e-12 || dot(position,position) < 1e-12)
        return vec2(0.0);
    vec3 v = normalize(-position);
    return clamp(vec2(dot(v,normalize(t)), dot(v,normalize(b)))
            / max(abs(dot(v,normalize(n))), 0.25) * GwoSurfaceTiming.w, vec2(-0.05), vec2(0.05));
}

// The mesh's UV metric is approximately isotropic, including its curved rim.
// Use square glyph cells; tiling changes size, never brightness or flow speed.
float gwoSurfaceDigit(vec2 uv, float tiling, float phase) {
    vec2 grid = uv * (480.0 * tiling) + vec2(0.0, phase * 2.0);
    vec2 cell = floor(grid);
    vec2 local = fract(grid);
    // Leave every other column empty without enlarging/clipping the glyphs.
    if (mod(cell.x, 2.0) >= 1.0) return 0.0;
    float alternate = mod(floor(cell.x * 0.5) + cell.y, 2.0);
    vec2 glyph = texture(GwoSurfaceMask, local).rg;
    return mix(glyph.r, glyph.g, alternate);
}

vec4 gwoAnimatedSurface(vec2 uv, vec3 position) {
    vec2 parallax = gwoSurfaceParallax(uv,position);
    if (GwoSurfaceMode == 1) {
        // Reference clip: narrow cyan/lilac bands on the edge and circular rim.
        // Keep the long-axis pattern anchored. Flow traverses the strip width (V),
        // rather than moving the entire rim/rail texture like a conveyor belt.
        vec2 strip = uv + parallax * 0.15;
        vec2 flowUv = vec2(strip.x * 4.0 * GwoSurfaceScreen.x,
                           strip.y * 0.25 + 0.35 + GwoSurfaceTiming.x);
        vec3 flow = texture(GwoSurfaceLayer1, fract(flowUv)).rgb;
        float back = gwoSurfaceDigit(strip, GwoSurfaceScreen.y, GwoSurfaceTiming.x);
        float front = gwoSurfaceDigit(strip + parallax * 0.1, GwoSurfaceScreen.z, GwoSurfaceTiming.x);
        vec3 color = flow * 0.18 + vec3(0.025,0.045,0.07);
        color += vec3(0.15,0.55,0.70) * (back * 0.75 + front * 0.25);
        return vec4(color, GwoSurfaceScreen.w);
    }
    vec3 mask = texture(GwoSurfaceMask,uv).rgb;
    if (GwoSurfaceMode == 4) {
        // R covers the blade inlay. G covers the blue gem and its narrow trim.
        vec2 pan = vec2(GwoSurfaceTiming.x, 0.0);
        vec2 shellUv = uv * GwoSurfaceScreen.y + pan;
        vec2 normalXY = textureGrad(GwoSurfaceLayer2, fract(shellUv),
                dFdx(shellUv), dFdy(shellUv)).rg * 2.0 - 1.0;
        vec2 skyUv = uv * GwoSurfaceScreen.x + pan + parallax + normalXY * GwoSurfaceTiming.w;
        vec4 sky = textureGrad(GwoSurfaceLayer1, fract(skyUv), dFdx(skyUv), dFdy(skyUv));
        float gain = GwoSurfaceScreen.w * mix(0.32, 1.0, sky.a);
        float coverage = max(mask.r * 0.80, mask.g * 0.55) * min(GwoSurfaceScreen.w, 1.0);
        return vec4(sky.rgb * gain, coverage);
    }
    if (GwoSurfaceMode == 3) {
        // Fixed packed G/B masks, moving grayscale flow. No Reborn-specific circuit colour.
        float pattern = pow(mask.g, GwoSurfaceEnergy.z);
        float lines = pow(mask.b, GwoSurfaceEnergy.w);
        float flow = texture(GwoSurfaceLayer1,
                fract(uv * GwoSurfaceScreen.x + vec2(0.0, GwoSurfaceTiming.x))).r;
        float breath = 0.75 + 0.25 * sin(6.2831853 * GwoSurfaceTiming.z);
        float distanceToScan = abs(fract(uv.y - GwoSurfaceTiming.y + 0.5) - 0.5);
        float scan = 1.0 - smoothstep(0.0, GwoSurfaceSparkle.w, distanceToScan);
        float coverage = clamp(pattern + lines, 0.0, 1.0);
        vec3 glow = GwoSurfaceTint.rgb * breath
                * (pattern * GwoSurfaceEnergy.x * (0.1 + 0.9 * flow)
                 + lines * GwoSurfaceEnergy.y * scan);
        return vec4(glow * GwoSurfaceScreen.w / max(coverage, 0.0001), coverage);
    }
    // Video confirms R is the coloured metal blade, NOT an emissive starfield.
    // Only the G inset carries circuitry. B lettering remains under its authored control.
    float pattern = pow(mask.g,GwoSurfaceEnergy.z);
    float lines = pow(mask.b,GwoSurfaceEnergy.w);
    vec3 circuit = texture(GwoSurfaceLayer2,fract(uv + parallax * 0.12)).rgb;
    vec3 stars = texture(GwoSurfaceLayer1,fract(uv * GwoSurfaceSparkle.x
            + parallax * 0.3 + vec2(GwoSurfaceTiming.z,0.0))).rgb;
    float distanceToScan = abs(fract(uv.y - GwoSurfaceTiming.y + 0.5) - 0.5);
    float scan = 1.0 - smoothstep(0.0,GwoSurfaceSparkle.w,distanceToScan);
    float edge = 1.0 - smoothstep(GwoSurfaceEdge.x,GwoSurfaceEdge.x + GwoSurfaceEdge.y,distanceToScan);
    float sparkle = pow(max(max(stars.r,stars.g),stars.b),10.0)
            * (0.5 + 0.5 * sin(6.2831853 * GwoSurfaceTiming.z + uv.x * 40.0));
    // Packed circuit channels are masks, not a green RGB colour image.
    vec3 circuitry = vec3(0.02,0.14,0.22) * circuit.r
                   + vec3(0.018,0.025,0.14) * circuit.g
                   + vec3(0.03,0.19,0.28) * circuit.b;
    vec3 glow = pattern * GwoSurfaceEnergy.x * circuitry * (0.65 + scan * 0.35);
    // The circuit stays anchored; a separately moving nebula colours its traces.
    // Do not fill the entire inset or its gaps with a bright starfield backdrop.
    float circuitCoverage = max(max(circuit.r,circuit.g),circuit.b);
    glow += pattern * circuitCoverage * stars * GwoSurfaceSparkle.z * 0.12;
    glow += pattern * GwoSurfaceTint.rgb * sparkle * circuit.r * GwoSurfaceSparkle.z * 0.12;
    glow += GwoSurfaceTint.rgb * lines * GwoSurfaceEnergy.y * (0.04 + edge * 0.2);
    float coverage = clamp(pattern * 0.8 + lines * min(GwoSurfaceEnergy.y,1.0) * 0.15,0.0,0.85);
    return vec4(glow * GwoSurfaceScreen.w / max(coverage,0.0001),coverage);
}
