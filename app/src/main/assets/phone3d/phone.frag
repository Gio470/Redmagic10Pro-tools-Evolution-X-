#version 300 es
// Draws every part of the phone model. Each part reflects a small photo studio that is described
// here in code, and uKind says what else it does: glow, show the fan's light, blur at speed. The
// kinds are named in scripts/make_phone_model.py and numbered in ui/phone3d/PhoneModel.kt.
precision highp float;

in vec3 vWorld;
in vec3 vNormal;
in vec2 vUv;
in vec3 vBody;

uniform vec3 uEye;
uniform vec4 uBase;
uniform float uMetal;
uniform float uRough;
uniform int uKind;
uniform mat4 uModel;

// The cameras, the flash and the fan, which come up through what lies under a see-through back:
// where each is on the back, in millimetres, and how wide.
uniform vec3 uHoles[5];

// The fan's light ring: its place in the phone, a colour for each quarter, how bright the whole of
// it is, and how far up each quarter is just then.
uniform vec3 uFanCentre;
uniform vec3 uFanA;
uniform vec3 uFanB;
uniform vec3 uFanC;
uniform vec3 uFanD;
uniform float uFanLevel;
uniform vec4 uFanLit;

uniform vec3 uLogoColor;
uniform float uLogoLevel;

// The shoulder triggers' lights.
uniform vec3 uTriggerColor;
uniform float uTriggerLevel;

// How much of the rotor is lost to blur, and how far that blur has turned.
uniform float uBlur;
uniform float uBlurTurn;

// The picture on the phone's screen.
uniform sampler2D uScreen;

out vec4 fragColor;

const float TAU = 6.2831853;

const int LED_FAN = 1;
const int LED_LOGO = 2;
const int DISPLAY = 3;
const int FAN_BLUR = 4;
const int GLOW_FAN = 5;
const int GLOW_LOGO = 6;
const int GLASS = 7;
const int FAN_CAVITY = 8;
const int LED_TRIGGER = 9;
const int GLOW_TRIGGER = 10;
// From here to COVER, all but FACETS have the holes left out of them.
const int UNDER = 11;
const int CLOTH = 12;
const int BRUSHED = 13;
const int COIL = 14;
const int CARBON = 15;
const int FACETS = 16;
const int COVER = 17;
const int TURNED = 18;
const int DUCT = 19;
const int SPUN = 20;

// The lit part of the screen, width over height, as scripts/make_phone_model.py cuts it.
const float SCREEN_SHAPE = 0.4538;

// Three lamps: a wide one high on the left, a tall strip on the right, a bar behind and above.
// Each is the direction to its middle and the two directions across its face.
const vec3 KEY_C = vec3(-0.5014, 0.6217, 0.6017);
const vec3 KEY_U = vec3(0.7682, 0.0, 0.6402);
const vec3 KEY_V = vec3(0.3980, 0.7832, -0.4776);
const vec3 FILL_C = vec3(0.7990, 0.0499, 0.5993);
const vec3 FILL_U = vec3(0.6000, 0.0, -0.8000);
const vec3 FILL_V = vec3(-0.0400, 0.9988, -0.0300);
const vec3 RIM_C = vec3(0.1502, 0.5507, -0.8211);
const vec3 RIM_U = vec3(-0.9837, 0.0, -0.1799);
const vec3 RIM_V = vec3(-0.0991, 0.8347, 0.5417);

// How far off the lamps stand, in metres. Near enough that their light falls away across the phone,
// and that what a flat part of it reflects changes from one end to the other.
const float LAMP_FAR = 0.40;
const float ROOM = 0.55;

// Half the phone's width in millimetres, which is where the vents open into the air duct.
const float VENT = 38.07;

// The opening in the border of a see-through back: left, bottom, right and top, in millimetres.
const vec4 WINDOW = vec4(-34.73, -78.69, 34.49, 78.25);

// Where the cover at the bottom of a see-through back begins.
const float COVER_TOP = -60.5;

// How much of a lamp shows in direction d. A rougher surface sees it with softer edges. The
// lamp is brightest at its middle, as a bulb behind a cloth is.
float lamp(vec3 d, vec3 c, vec3 u, vec3 v, vec2 size, float soft) {
    float along = dot(d, c);
    vec2 p = vec2(dot(d, u), dot(d, v)) / max(along, 0.05);
    vec2 edge = vec2(1.0) - smoothstep(size - soft, size + soft, abs(p));
    vec2 off = p / size;
    return edge.x * edge.y * smoothstep(0.0, 0.2, along) * (1.22 - 0.42 * min(dot(off, off), 1.6));
}

// What a surface of the given roughness sees of the studio in direction d.
vec3 studio(vec3 d, float rough) {
    float soft = 0.03 + 0.25 * rough + 1.2 * rough * rough;
    // A dark floor that gives a little light back, and a paler wall and ceiling above it.
    vec3 col = mix(vec3(0.055, 0.053, 0.055), vec3(0.44, 0.455, 0.49), smoothstep(-0.55, 0.95, d.y));
    col += vec3(0.05, 0.047, 0.044) * (1.0 - smoothstep(-1.0, -0.35, d.y));
    col += vec3(2.4, 2.35, 2.25) * lamp(d, KEY_C, KEY_U, KEY_V, vec2(0.60, 0.34), soft);
    col += vec3(1.3, 1.34, 1.4) * lamp(d, FILL_C, FILL_U, FILL_V, vec2(0.16, 0.85), soft);
    col += vec3(1.7) * lamp(d, RIM_C, RIM_U, RIM_V, vec2(0.90, 0.14), soft);
    return col;
}

// A lamp's light on a surface facing n at a place in the studio. It wraps a little way round, as
// light from something wide does.
float falls(vec3 n, vec3 at, vec3 lamp) {
    vec3 way = lamp * LAMP_FAR - at;
    float near = LAMP_FAR * LAMP_FAR / dot(way, way);
    return clamp((dot(n, normalize(way)) + 0.18) / 1.18, 0.0, 1.0) * near;
}

// The light that falls on a matt surface facing n.
vec3 irradiance(vec3 n, vec3 at) {
    vec3 col = mix(vec3(0.27, 0.265, 0.265), vec3(0.50, 0.505, 0.525), n.y * 0.5 + 0.5);
    col += vec3(0.62, 0.605, 0.575) * falls(n, at, KEY_C);
    col += vec3(0.17, 0.175, 0.185) * falls(n, at, FILL_C);
    col += vec3(0.10) * max(n.z, 0.0);
    return col;
}

// How much of what is in front of a surface comes back off it, over every angle it leans at.
// The fit to the usual microfacet sums that Brian Karis published in "Physically Based Shading on
// Mobile" (2014).
vec3 mirror(vec3 f0, float rough, float nv) {
    vec4 r = rough * vec4(-1.0, -0.0275, -0.572, 0.022) + vec4(1.0, 0.0425, 1.04, -0.04);
    float a = min(r.x * r.x, exp2(-9.28 * nv)) * r.x + r.y;
    vec2 ab = vec2(-1.04, 1.04) * a + r.zw;
    return f0 * ab.x + min(ab.y, 1.0) * clamp(f0.g * 50.0, 0.0, 1.0);
}

// Light to screen colour: bright values roll off instead of clipping. Where one colour is far
// brighter than the screen goes, some of it spills into the others, which reads as brightness.
vec3 encode(vec3 c) {
    float excess = max(max(c.r, max(c.g, c.b)) - 1.0, 0.0);
    c += excess * 0.07;
    vec3 over = max(c - 0.8, 0.0) / 0.2;
    vec3 soft = min(c, vec3(0.8)) + 0.2 * over / (1.0 + over);
    return pow(max(soft, 0.0), vec3(0.4545));
}

float quarter(float q, float centre) {
    float d = abs(q - centre);
    d = min(d, 4.0 - d);
    return 1.0 - smoothstep(0.3, 0.7, d);
}

// How much each quarter lights a point `turn` of the way round the ring.
vec4 quarters(float turn) {
    float q = fract(turn) * 4.0;
    return uFanLit * vec4(quarter(q, 0.5), quarter(q, 1.5), quarter(q, 2.5), quarter(q, 3.5));
}

// The ring's colour there, which a quarter that is dark has no part in.
vec3 ringColour(float turn) {
    vec4 w = quarters(turn);
    return (uFanA * w.x + uFanB * w.y + uFanC * w.z + uFanD * w.w) / max(w.x + w.y + w.z + w.w, 0.0001);
}

// And how brightly it is lit there.
float ringLevel(float turn) {
    return uFanLevel * dot(quarters(turn), vec4(1.0));
}

// What the screen shows: the picture, filling it, with what does not fit cut off evenly from both
// sides or from top and bottom.
vec3 wallpaper(vec2 uv) {
    vec2 size = vec2(textureSize(uScreen, 0));
    float shape = size.x / size.y;
    vec2 keep = shape > SCREEN_SHAPE ? vec2(SCREEN_SHAPE / shape, 1.0) : vec2(1.0, shape / SCREEN_SHAPE);
    // A picture's first row is its top, and uv runs up the screen from the bottom.
    vec3 c = texture(uScreen, (vec2(uv.x, 1.0 - uv.y) - 0.5) * keep + 0.5).rgb;
    return pow(c, vec3(2.2));
}

// How much daylight gets as far into the air duct as x, from the nearer vent.
float daylight(float x) {
    float deep = max(VENT - abs(x), 0.0);
    return 0.8 / (1.0 + 0.16 * deep + 0.012 * deep * deep);
}

// How much of what is under a light's glow the glow covers. The rest of it is added on top, so it
// shines on a dark back and still colours a white one.
const float SPILL = 0.82;

float hash(float n) {
    return fract(sin(n * 12.9898) * 43758.5453);
}

// Smooth noise along a line.
float grain(float x) {
    float i = floor(x), f = fract(x);
    return mix(hash(i), hash(i + 1.0), f * f * (3.0 - 2.0 * f));
}

// How far p is outside a box with rounded corners, or less than nothing inside it, and the way out.
vec3 outside(vec2 p, vec2 centre, vec2 size, float corner) {
    vec2 q = abs(p - centre) - size + corner, way = sign(p - centre);
    if (q.x > 0.0 && q.y > 0.0) return vec3(length(q) - corner, way * normalize(q));
    return q.x > q.y ? vec3(q.x - corner, way.x, 0.0) : vec3(q.y - corner, 0.0, way.y);
}

// The back's patterns, in millimetres across it. Each changes the colour, and which way that bit of
// the surface leans, and gives way to its own average where it is too fine for the screen to show.
void pattern(vec2 p, inout vec3 base, inout vec2 lean) {
    float px = max(length(fwidth(p)) * 0.7071, 0.0001);
    if (uKind == CLOTH) {
        // Rows of small raised diamonds, each row half a step along from the last. They stand
        // out less on the cover at the bottom.
        vec2 q = fract(vec2(p.x / 1.02 + p.y / 1.08, p.x / 1.02 - p.y / 1.08)) - 0.5;
        vec2 at = vec2((q.x + q.y) * 0.51, (q.x - q.y) * 0.54);
        float stud = 1.0 - smoothstep(0.24 - px, 0.24 + px, abs(at.x) + abs(at.y));
        float fine = smoothstep(0.28, 0.6, px);
        base *= p.y < COVER_TOP ? mix(0.78, 0.94, mix(stud, 0.21, fine)) : mix(0.90, 1.45, mix(stud, 0.21, fine));
        lean = at * stud * (1.0 - fine) * 1.6;
    } else if (uKind == BRUSHED) {
        float line = mix(grain(p.y * 9.0) * 0.6 + grain(p.y * 23.0 + 7.0) * 0.4, 0.5, smoothstep(0.03, 0.14, px));
        base *= 0.90 + 0.20 * line;
        lean = vec2(-p.x * 0.0075, (line - 0.5) * 0.10);
    } else if (uKind == COIL) {
        // Round the board the turns follow it; on the far side of the flash, the coil's own edge.
        vec3 turn = p.x < 7.47 ? outside(p, vec2(-12.53, 62.435), vec2(14.7, 8.425), 1.0)
                               : outside(p, vec2(-6.23, 62.935), vec2(20.0, 13.275), 5.2);
        float at = fract(turn.x / 0.42 + (p.x < 7.47 ? 0.262 : 0.0)) - 0.5;
        float gap = 1.0 - smoothstep(0.07 - px, 0.07 + px, abs(at) * 0.42);
        float fine = smoothstep(0.13, 0.32, px);
        base *= mix(1.0, 0.40, mix(gap, 0.33, fine));
        lean = turn.yz * sin(at * TAU) * -0.22 * (1.0 - fine);
    } else if (uKind == CARBON) {
        // Two over, two under: each square shows the thread that runs across it or the one up it.
        vec2 cell = floor(p), f = p - cell - 0.5;
        bool across = mod(cell.x - cell.y, 4.0) < 2.0;
        float fade = 1.0 - smoothstep(0.25, 0.7, px);
        base *= mix(1.0, across ? 1.55 : 0.55, fade);
        lean = (across ? vec2(0.10, f.y * 0.55) : vec2(f.x * 0.55, -0.12)) * fade;
    } else if (uKind == FACETS) {
        // Bands three ways across it, each leaning a little differently.
        float a = hash(floor(p.x / 9.5 + 0.35));
        float b = hash(floor((p.x * 0.86 + p.y * 0.5) / 27.0) + 17.0);
        float c = hash(floor((p.x * 0.86 - p.y * 0.5) / 31.0) + 41.0);
        // Darker towards the bottom of the phone.
        base *= (0.2 + 0.6 * a + 1.1 * b + 0.8 * c) * mix(0.35, 1.3, smoothstep(-75.0, 70.0, p.y));
        lean = vec2(b - c, a - b) * 0.05;
    }
}

void main() {
    if (uKind >= UNDER && uKind <= COVER && uKind != FACETS) {
        for (int i = 0; i < 5; i++) {
            if (distance(vBody.xy, uHoles[i].xy) < uHoles[i].z) discard;
        }
    }

    // Light thrown on the glass round a lit zone. Its colour is laid over what is under it.
    if (uKind == GLOW_FAN) {
        float fall = vUv.y * vUv.y;
        float a = ringLevel(vUv.x) * fall * (0.30 + 0.34 * fall);
        fragColor = vec4(encode(ringColour(vUv.x) * 1.3) * a, a * SPILL);
        return;
    }
    if (uKind == GLOW_LOGO) {
        float fall = max(1.0 - length((vUv - 0.5) * 2.0), 0.0);
        float a = uLogoLevel * fall * fall * (0.26 + 0.34 * fall);
        fragColor = vec4(encode(uLogoColor * 1.3) * a, a * SPILL);
        return;
    }
    if (uKind == GLOW_TRIGGER) {
        // vUv is where this is from the middle of the lit slit, in millimetres along it and across.
        // The light starts at the slit's edge and reaches 3.4 from there.
        float off = length(vec2(max(abs(vUv.x) - 3.08, 0.0), vUv.y)) - 0.62;
        float fall = clamp(1.0 - off / 3.4, 0.0, 1.0);
        float a = uTriggerLevel * fall * fall * 0.5;
        fragColor = vec4(encode(uTriggerColor * 1.3) * a, a * SPILL);
        return;
    }

    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    float nv = clamp(dot(n, v), 0.0, 1.0);
    vec3 base = uBase.rgb;
    if (uKind >= CLOTH && uKind <= FACETS) {
        vec2 lean = vec2(0.0);
        pattern(vBody.xy, base, lean);
        // These all lie flat on the back, which faces the phone's -Z.
        n = normalize(mat3(uModel) * vec3(lean, -1.0));
        nv = clamp(dot(n, v), 0.0, 1.0);
    }

    // What is under the back's glass gives off little shine of its own: the glass has it instead.
    bool under = uKind >= UNDER && uKind < FACETS;
    vec3 f0 = mix(vec3(under ? 0.008 : 0.04), base, uMetal);
    // The room is not endless: what a surface mirrors depends on where it is as well.
    vec3 seen = studio(normalize(reflect(-v, n) * ROOM + vWorld), uRough);
    if (uKind == BRUSHED) {
        // Brushing runs across, so what it mirrors is smeared up and down.
        vec3 up = normalize(mat3(uModel) * vec3(0.0, 1.0, 0.0));
        for (int i = 1; i <= 2; i++) {
            float tip = float(i) * 0.17;
            seen += studio(normalize(reflect(-v, normalize(n + up * tip)) * ROOM + vWorld), uRough);
            seen += studio(normalize(reflect(-v, normalize(n - up * tip)) * ROOM + vWorld), uRough);
        }
        seen *= 0.2;
    } else if (uKind == TURNED || uKind == SPUN) {
        // Turned on a lathe: fine rings, which smear what it mirrors out from its middle and leave
        // the bright wedges such a face has. vUv is how far this is from the middle, up and across: the
        // one kind is on the phone's side, the other on its back.
        vec3 out_ = normalize(mat3(uModel) * (uKind == SPUN ? vec3(vUv, 0.0) : vec3(0.0, vUv)));
        for (int i = 1; i <= 3; i++) {
            float tip = float(i) * 0.19;
            seen += studio(normalize(reflect(-v, normalize(n + out_ * tip)) * ROOM + vWorld), uRough);
            seen += studio(normalize(reflect(-v, normalize(n - out_ * tip)) * ROOM + vWorld), uRough);
        }
        float r = length(vUv);
        float line = mix(grain(r * 16.0), 0.5, smoothstep(0.02, 0.09, fwidth(r)));
        seen *= (0.84 + 0.32 * line) / 7.0;
    }
    vec3 shine = seen * mirror(f0, uRough, nv) * (under ? 0.8 : 1.0);

    // Whatever lies below the glass is shaded where the border and the cameras stand over it.
    float open = 1.0;
    if (under) {
        vec2 low = vBody.xy - WINDOW.xy, high = WINDOW.zw - vBody.xy;
        float edge = min(min(low.x, low.y), min(high.x, high.y));
        open = mix(0.50, 1.0, smoothstep(-0.2, 2.4, edge));
        for (int i = 0; i < 5; i++) {
            open *= mix(0.58, 1.0, smoothstep(0.0, 1.7, distance(vBody.xy, uHoles[i].xy) - uHoles[i].z));
        }
    }
    vec3 col = (base * (1.0 - uMetal) * irradiance(n, vWorld) + shine) * open;

    // The fan's ring lights the back round it, and what stands on it, by each part's own colour.
    if (uKind != LED_FAN && uKind != FAN_CAVITY && uKind != FAN_BLUR && uKind != GLASS && uKind != COVER && uFanLevel > 0.0) {
        vec2 away = vBody.xy - uFanCentre.xy;
        float reach = max(length(away) - 5.4, 0.0);
        // Only what faces out of the back, and is at the back.
        float back = 1.0 - smoothstep(-4.2, -2.6, vBody.z);
        if (reach < 14.0 && back > 0.0) {
            float turn = atan(away.y, away.x + 0.0001) / TAU;
            float lit = ringLevel(turn) * back / (1.0 + 0.9 * reach + 0.35 * reach * reach) * (1.0 - smoothstep(6.0, 14.0, reach));
            col += (base * 0.75 + 0.01) * ringColour(turn) * lit;
        }
    }

    // The fan's own well ends this far in, and the air duct is under it.
    bool ducted = vBody.z > uFanCentre.z + 2.25;
    if (uKind == DUCT || (uKind == FAN_BLUR && ducted)) {
        // In the air duct: daylight comes in at the vents and fades, and the fan's rings light it.
        vec2 away = vBody.xy - uFanCentre.xy;
        float turn = atan(away.y, away.x + 0.0001) / TAU;
        float reach = max(length(away) - 6.8, 0.0);
        col *= daylight(vBody.x);
        // Further off, the ring's colours run together.
        vec3 all = (uFanA * uFanLit.x + uFanB * uFanLit.y + uFanC * uFanLit.z + uFanD * uFanLit.w) * 0.25 * uFanLevel;
        vec3 light = mix(ringColour(turn) * ringLevel(turn), all, 0.85 * smoothstep(0.0, 5.0, reach));
        light /= (1.0 + 0.16 * reach + 0.006 * reach * reach);
        // Between the vanes it is dark, which is what tells one from the next.
        float vane = mix(0.10, 1.0, smoothstep(4.4, 6.05, length(away)));
        col = (col + (base * 2.4 + 0.012) * light) * vane;
        float a = 1.0;
        if (uKind == FAN_BLUR) a = uBlur * (0.62 + 0.38 * (0.5 + 0.5 * sin(TAU * (vUv.x * 3.0 - uBlurTurn))));
        fragColor = vec4(encode(col) * a, a);
        return;
    }

    if (uKind == GLASS || uKind == COVER) {
        // Clear: only what it reflects is added to what is behind it.
        fragColor = vec4(min(shine * (uKind == COVER ? 1.0 : 1.6), vec3(1.0)), uBase.a);
        return;
    }

    if (uKind == LED_FAN) {
        // Unlit, a ring in the duct is as dark as what is round it.
        if (ducted) col *= 0.35 * daylight(vBody.x);
        float lit = ringLevel(vUv.x);
        float across = 1.0 - abs(vUv.y * 2.0 - 1.0);
        vec3 glow = ringColour(vUv.x) * (0.85 + 1.0 * smoothstep(0.0, 0.9, across));
        col = col * (1.0 - 0.8 * lit) + glow * lit;
    } else if (uKind == LED_LOGO) {
        col = mix(col, uLogoColor * 1.75 + vec3(0.035), uLogoLevel);
    } else if (uKind == LED_TRIGGER) {
        col = mix(col, uTriggerColor * 1.75 + vec3(0.035), uTriggerLevel);
    } else if (uKind == FAN_CAVITY || uKind == FAN_BLUR) {
        // Inside the fan's well: the studio reaches less of it the deeper it goes, and the ring lights it.
        vec2 away = vBody.xy - uFanCentre.xy;
        float turn = uKind == FAN_BLUR ? vUv.x : atan(away.y, away.x + 0.0001) / TAU;
        float depth = clamp((vBody.z - uFanCentre.z) / 2.2, 0.0, 1.0);
        col *= mix(1.0, 0.4, depth);
        col += (base * 2.0 + 0.015) * ringColour(turn) * ringLevel(turn);
        if (uKind == FAN_BLUR) {
            float streaks = 0.5 + 0.5 * sin(TAU * (vUv.x * 3.0 - uBlurTurn));
            float a = uBlur * (0.62 + 0.38 * streaks);
            fragColor = vec4(encode(col) * a, a);
            return;
        }
    } else if (uKind == DISPLAY) {
        col = wallpaper(vUv) + shine;
    }

    // A grain too fine to see, which keeps slow changes of shade from showing as bands.
    float speck = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
    fragColor = vec4(encode(col) + speck / 255.0, 1.0);
}
