/**
 * The landscape of the homepage: the real valley of the Palouse River in 3D, drawn with WebGL 2 and no library.
 *
 * The ground comes from elevation data of the U.S. Geological Survey (24 by 24 km, images/terrain/heights.webp),
 * the pictures on it from its aerial photographs. Heights are drawn RELIEF times as high as they are, otherwise
 * hills of 100 m would not show in a view of 20 km. The camera starts low over the valley and ends straight above
 * the sample parcel, where the ground is drawn flat: that last view lies exactly over the photograph of the next scene.
 *
 * Positions are pixels of the photograph (2880 by 1620, MPP metres each), so the parcel uses the same numbers everywhere.
 */
const BOX = { x0: -5903.76, y0: -10619.59, size: 14687.51 };
const MPP = 1.634041;
const PHOTO = { width: 2880, height: 1620 };
const RELIEF = 2.4;
const BASE = 640;               // metres above sea level that count as zero
const VIEW_ANGLE = 36;          // degrees, vertical
const START = { x: 1720, y: 500, distance: 3900, pitch: 9, yaw: -26 };
const SETTLED = { x: 1560, y: 640, distance: 3000, pitch: 13, yaw: -14 };

const GROUND_VERTEX = `#version 300 es
uniform mat4 view; uniform float relief;
in vec3 place; in vec2 slope;
out vec2 at; out float metres; out vec3 normal; out vec3 world;
void main() {
    at = place.xz; metres = place.y;
    normal = normalize(vec3(-slope.x * relief, 1.0, -slope.y * relief));
    world = vec3((place.x - ${PHOTO.width / 2}.0) * ${MPP}, (place.y - ${BASE}.0) * relief, (place.z - ${PHOTO.height / 2}.0) * ${MPP});
    gl_Position = view * vec4(world, 1.0);
}`;
const GROUND_FRAGMENT = `#version 300 es
precision highp float;
uniform sampler2D near; uniform sampler2D wide;
uniform vec3 eye; uniform float mood; uniform float survey;
in vec2 at; in float metres; in vec3 normal; in vec3 world;
out vec4 color;
void main() {
    vec2 photo = at / vec2(${PHOTO.width}.0, ${PHOTO.height}.0);
    vec3 ground = texture(wide, (at - vec2(${BOX.x0}, ${BOX.y0})) / ${BOX.size}).rgb;
    vec2 edge = smoothstep(vec2(0.0), vec2(0.07, 0.1), photo) * smoothstep(vec2(0.0), vec2(0.07, 0.1), 1.0 - photo);
    ground = mix(ground, texture(near, photo).rgb, mix(edge.x * edge.y, step(0.0, min(min(photo.x, photo.y), min(1.0 - photo.x, 1.0 - photo.y))), 1.0 - mood));
    // A low evening sun from the west: the slopes that face it are warm, the others cool.
    float sun = dot(normalize(normal), normalize(vec3(-0.82, 0.42, 0.26)));
    vec3 lit = ground * mix(vec3(0.34, 0.44, 0.56), vec3(1.72, 1.42, 1.02), smoothstep(-0.12, 0.98, sun));
    ground = mix(ground, lit, mood);
    // Contour lines every 10 metres, spreading outwards from the parcel.
    float line = metres / 10.0;
    float width = fwidth(line);
    float contour = (1.0 - smoothstep(0.0, 1.3, abs(fract(line - 0.5) - 0.5) / width)) * (1.0 - smoothstep(0.25, 0.6, width));
    float from = distance(at, vec2(1540.0, 720.0));
    float ring = survey * 3400.0;
    contour *= smoothstep(ring, ring - 500.0, from) * 0.42;
    ground = mix(ground, vec3(1.0), contour);
    // Evening haze: the far hills go into the sky.
    float away = distance(world, eye);
    float haze = (1.0 - exp(-pow(away / 11500.0, 1.7))) * mood;
    color = vec4(mix(ground, vec3(0.86, 0.74, 0.58), haze), 1.0);
}`;
const SKY_VERTEX = `#version 300 es
uniform vec4 lens; out float up;
const vec2 corner[3] = vec2[3](vec2(-1.0, -1.0), vec2(3.0, -1.0), vec2(-1.0, 3.0));
void main() { vec2 p = corner[gl_VertexID]; up = lens.x + p.y * lens.y; gl_Position = vec4(p, 0.9999, 1.0); }`;
const SKY_FRAGMENT = `#version 300 es
precision highp float;
in float up; out vec4 color;
void main() {
    vec3 sky = mix(vec3(0.86, 0.74, 0.58), vec3(0.37, 0.45, 0.46), smoothstep(0.0, 0.085, up));
    color = vec4(mix(sky, vec3(0.10, 0.19, 0.24), smoothstep(0.05, 0.34, up)), 1.0);
}`;
/* The boundary: a ribbon that is equally wide on the screen at every distance. */
const LINE_VERTEX = `#version 300 es
uniform mat4 view; uniform float relief; uniform vec2 screen; uniform float thick;
in vec3 here; in vec3 next; in vec2 side;
out float along;
vec4 put(vec3 p) { return view * vec4((p.x - ${PHOTO.width / 2}.0) * ${MPP}, (p.y - ${BASE}.0) * relief + 5.0, (p.z - ${PHOTO.height / 2}.0) * ${MPP}, 1.0); }
void main() {
    vec4 a = put(here); vec4 b = put(next);
    vec2 way = normalize((b.xy / b.w - a.xy / a.w) * screen);
    a.xy += vec2(-way.y, way.x) * side.x * thick / screen * a.w;
    along = side.y; gl_Position = a;
}`;
const LINE_FRAGMENT = `#version 300 es
precision highp float;
uniform float drawn; uniform vec4 paint; in float along; out vec4 color;
void main() { if (along > drawn) discard; color = paint; }`;

const mix = (a, b, t) => a + (b - a) * t;
const smooth = (t) => t * t * t * (t * (t * 6 - 15) + 10);
const radians = (degrees) => (degrees * Math.PI) / 180;

async function picture(url) {
    const image = new Image();
    image.decoding = 'async';
    image.src = url;
    await image.decode();
    return image;
}

/** Metres above sea level at a position of the photograph, softly between the measured points. */
async function readHeights() {
    const image = await picture('images/terrain/heights.webp');
    const n = image.naturalWidth;
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = n;
    const context = canvas.getContext('2d', { willReadFrequently: true });
    context.drawImage(image, 0, 0);
    const pixels = context.getImageData(0, 0, n, n).data;
    const metres = new Float32Array(n * n);
    for (let i = 0; i < metres.length; i += 1) {
        metres[i] = (pixels[i * 4] * 256 + pixels[i * 4 + 1]) / 4 + 560;
    }
    const at = (x, y) => metres[Math.max(0, Math.min(n - 1, y)) * n + Math.max(0, Math.min(n - 1, x))];
    const curve = (a, b, c, d, t) => b + 0.5 * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)));
    return (px, py) => {
        const fx = ((px - BOX.x0) / BOX.size) * n - 0.5;
        const fy = ((py - BOX.y0) / BOX.size) * n - 0.5;
        const x = Math.floor(fx);
        const y = Math.floor(fy);
        const row = (dy) => curve(at(x - 1, y + dy), at(x, y + dy), at(x + 1, y + dy), at(x + 2, y + dy), fx - x);
        return curve(row(-1), row(0), row(1), row(2), fy - y);
    };
}

/** A grid that is fine around the parcel and coarse towards the horizon. */
function buildGround(heightAt, cells) {
    const spread = (t, middle, low, high) => {
        const v = t * 2 - 1;
        return middle + (v < 0 ? middle - low : high - middle) * (0.16 * v + 0.84 * v ** 3);
    };
    const n = cells + 1;
    const xs = Array.from({ length: n }, (_, i) => spread(i / cells, 1500, BOX.x0 + 10, BOX.x0 + BOX.size - 10));
    const ys = Array.from({ length: n }, (_, i) => spread(i / cells, 700, BOX.y0 + 10, BOX.y0 + BOX.size - 10));
    const data = new Float32Array(n * n * 5);
    for (let j = 0, k = 0; j < n; j += 1) {
        for (let i = 0; i < n; i += 1, k += 5) {
            const [x, y] = [xs[i], ys[j]];
            data[k] = x;
            data[k + 1] = heightAt(x, y);
            data[k + 2] = y;
            data[k + 3] = (heightAt(x + 20, y) - heightAt(x - 20, y)) / (40 * MPP);
            data[k + 4] = (heightAt(x, y + 20) - heightAt(x, y - 20)) / (40 * MPP);
        }
    }
    const index = new Uint32Array(cells * cells * 6);
    for (let j = 0, k = 0; j < cells; j += 1) {
        for (let i = 0; i < cells; i += 1) {
            const a = j * n + i;
            index.set([a, a + n, a + 1, a + 1, a + n, a + n + 1], k);
            k += 6;
        }
    }
    return { data, index };
}

/** The boundary as a ribbon; `along` runs from 0 to 1 once around. */
function buildLine(points, heightAt) {
    const places = [];
    points.forEach(([x, y], i) => {
        const [x2, y2] = points[(i + 1) % points.length];
        const parts = Math.max(1, Math.ceil(Math.hypot(x2 - x, y2 - y) / 12));
        for (let k = 0; k < parts; k += 1) {
            const [px, py] = [mix(x, x2, k / parts), mix(y, y2, k / parts)];
            places.push([px, heightAt(px, py), py]);
        }
    });
    places.push(places[0], places[1]);
    const count = places.length - 1;
    const data = new Float32Array(count * 2 * 8);
    for (let i = 0; i < count; i += 1) {
        for (const [s, side] of [[0, -1], [1, 1]]) {
            data.set([...places[i], ...places[i + 1], side, i / (count - 1)], (i * 2 + s) * 8);
        }
    }
    return { data, count: count * 2 };
}

function program(gl, vertex, fragment) {
    const made = gl.createProgram();
    for (const [kind, source] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, fragment]]) {
        const shader = gl.createShader(kind);
        gl.shaderSource(shader, source);
        gl.compileShader(shader);
        gl.attachShader(made, shader);
    }
    gl.linkProgram(made);
    if (!gl.getProgramParameter(made, gl.LINK_STATUS)) {
        throw new Error(`The landscape shader failed: ${gl.getProgramInfoLog(made)}`);
    }
    const uniform = {};
    for (let i = 0; i < gl.getProgramParameter(made, gl.ACTIVE_UNIFORMS); i += 1) {
        const { name } = gl.getActiveUniform(made, i);
        uniform[name] = gl.getUniformLocation(made, name);
    }
    return { made, uniform };
}

function texture(gl, unit, image) {
    const made = gl.createTexture();
    gl.activeTexture(gl.TEXTURE0 + unit);
    gl.bindTexture(gl.TEXTURE_2D, made);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, image);
    gl.generateMipmap(gl.TEXTURE_2D);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    const sharp = gl.getExtension('EXT_texture_filter_anisotropic');
    if (sharp) {
        gl.texParameterf(gl.TEXTURE_2D, sharp.TEXTURE_MAX_ANISOTROPY_EXT, Math.min(8, gl.getParameter(sharp.MAX_TEXTURE_MAX_ANISOTROPY_EXT)));
    }
}

function rendererName(gl) {
    const info = gl.getExtension('WEBGL_debug_renderer_info');
    return String(gl.getParameter(info ? info.UNMASKED_RENDERER_WEBGL : gl.RENDERER));
}

/**
 * @param canvas  the canvas to draw on
 * @param points  the corners of the parcel, in pixels of the photograph
 * @param small   true on phones: a smaller photograph and a coarser grid
 * @returns draw(state) and project(x, y); state = { rise 0..1 to straight above, arrive 0..1, drawn 0..1, survey 0..1, lookX, lookY }
 */
export async function createLandscape(canvas, points, { small = false } = {}) {
    const gl = canvas.getContext('webgl2', { antialias: true, alpha: false, powerPreference: 'low-power', failIfMajorPerformanceCaveat: true });
    if (!gl || /swiftshader|llvmpipe|software|basic render/i.test(rendererName(gl))) { // without a graphics chip every frame would block the page
        return null;
    }
    const [heightAt, nearImage, wideImage] = await Promise.all([readHeights(),
        picture(`images/land/valley-${small ? 1920 : 2560}.webp`), picture(`images/terrain/wide-2048.webp`)]);
    const ground = program(gl, GROUND_VERTEX, GROUND_FRAGMENT);
    const sky = program(gl, SKY_VERTEX, SKY_FRAGMENT);
    const line = program(gl, LINE_VERTEX, LINE_FRAGMENT);

    const mesh = buildGround(heightAt, small ? 280 : 340);
    const arrays = (data, made, fields, stride) => {
        const vao = gl.createVertexArray();
        gl.bindVertexArray(vao);
        gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
        gl.bufferData(gl.ARRAY_BUFFER, data, gl.STATIC_DRAW);
        for (const [name, size, offset] of fields) {
            const at = gl.getAttribLocation(made, name);
            gl.enableVertexAttribArray(at);
            gl.vertexAttribPointer(at, size, gl.FLOAT, false, stride * 4, offset * 4);
        }
        return vao;
    };
    const groundArrays = arrays(mesh.data, ground.made, [['place', 3, 0], ['slope', 2, 3]], 5);
    gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, gl.createBuffer());
    gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, mesh.index, gl.STATIC_DRAW);
    const outline = buildLine(points, heightAt);
    const lineArrays = arrays(outline.data, line.made, [['here', 3, 0], ['next', 3, 3], ['side', 2, 6]], 8);
    const empty = gl.createVertexArray();
    texture(gl, 0, nearImage);
    texture(gl, 1, wideImage);
    gl.enable(gl.DEPTH_TEST);
    gl.enable(gl.BLEND);
    gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ONE, gl.ONE);

    let view = new Float32Array(16);
    let relief = RELIEF;
    let size = { width: 0, height: 0 };

    function resize() {
        const box = canvas.getBoundingClientRect();
        const scale = Math.min(window.devicePixelRatio || 1, small ? 1.5 : 1.75, 2600 / Math.max(1, canvas.clientWidth));
        size = { width: canvas.clientWidth || box.width, height: canvas.clientHeight || box.height };
        canvas.width = Math.round(size.width * scale);
        canvas.height = Math.round(size.height * scale);
        gl.viewport(0, 0, canvas.width, canvas.height);
    }

    /** The camera for this state, as one matrix for positions in metres. */
    function aim({ rise, arrive, lookX = 0, lookY = 0 }) {
        const up = smooth(rise);
        const settle = 1 - (1 - arrive) ** 3;
        const ratio = size.width / size.height;
        const half = Math.tan(radians(VIEW_ANGLE / 2));
        // Straight above, the view shows what the next scene shows: its photograph covers the frame.
        const cover = Math.max(size.width, (size.height * 16) / 9);
        const middle = Math.min(0.52, 0.5 + (cover - size.width) / 2 / cover);
        const above = { x: middle * PHOTO.width, y: 0.5 * PHOTO.height, distance: ((size.height / cover) * PHOTO.width * MPP) / 2 / half };
        const from = Object.fromEntries(Object.keys(START).map((key) => [key, mix(START[key], SETTLED[key], settle)]));
        if (ratio < 1) { // a tall window sees less to the sides
            from.distance *= mix(1, 1.55, Math.min(1, (1 - ratio) * 1.6));
            from.pitch += 1;
        }
        const pitch = radians(mix(from.pitch + lookY * 1.2, 90, up));
        const yaw = radians((from.yaw + lookX * 2.5) * (1 - up));
        const distance = Math.exp(mix(Math.log(from.distance), Math.log(above.distance), up));
        relief = mix(RELIEF, 0, smooth(Math.max(0, (rise - 0.35) / 0.65)));
        const floor = (heightAt(1540, 720) - BASE) * relief;
        const target = [(mix(from.x, above.x, up) - PHOTO.width / 2) * MPP, floor, (mix(from.y, above.y, up) - PHOTO.height / 2) * MPP];
        const ahead = [Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), -Math.cos(yaw) * Math.cos(pitch)];
        const right = [Math.cos(yaw), 0, Math.sin(yaw)];
        const top = [right[1] * ahead[2] - right[2] * ahead[1], right[2] * ahead[0] - right[0] * ahead[2], right[0] * ahead[1] - right[1] * ahead[0]];
        const eye = target.map((v, i) => v - ahead[i] * distance);
        const dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        // The parcel stands to the right of the words, or above them on phones.
        const shiftX = (ratio < 1 ? 0 : 0.18) * (1 - up);
        const shiftY = (ratio < 1 ? -0.36 : -0.34) * (1 - up);
        const [nearest, farthest] = [distance * 0.05, distance + 30000];
        const [fx, fy, a, b] = [1 / (half * ratio), 1 / half, (farthest + nearest) / (farthest - nearest), (-2 * farthest * nearest) / (farthest - nearest)];
        for (let i = 0; i < 4; i += 1) {
            const pick = (axis) => (i < 3 ? axis[i] : -dot(axis, eye));
            const depth = pick(ahead);
            view[i * 4] = fx * pick(right) + shiftX * depth;
            view[i * 4 + 1] = fy * pick(top) + shiftY * depth;
            view[i * 4 + 2] = a * depth + (i === 3 ? b : 0);
            view[i * 4 + 3] = depth;
        }
        return { eye, mood: 1 - smooth(Math.max(0, Math.min(1, (rise - 0.3) / 0.62))), lens: [-Math.tan(pitch) - shiftY * half, half, 0, 0], flat: up };
    }

    function draw(state) {
        const { eye, mood, lens, flat } = aim(state);
        gl.clear(gl.DEPTH_BUFFER_BIT);
        if (flat < 0.8) {
            gl.useProgram(sky.made);
            gl.bindVertexArray(empty);
            gl.uniform4fv(sky.uniform.lens, lens);
            gl.drawArrays(gl.TRIANGLES, 0, 3);
        }
        gl.useProgram(ground.made);
        gl.bindVertexArray(groundArrays);
        gl.uniformMatrix4fv(ground.uniform.view, false, view);
        gl.uniform1f(ground.uniform.relief, relief);
        gl.uniform3fv(ground.uniform.eye, eye);
        gl.uniform1f(ground.uniform.mood, mood);
        gl.uniform1f(ground.uniform.survey, state.survey * (1 - smooth(Math.max(0, (state.rise - 0.7) / 0.3))));
        gl.uniform1i(ground.uniform.near, 0);
        gl.uniform1i(ground.uniform.wide, 1);
        gl.drawElements(gl.TRIANGLES, mesh.index.length, gl.UNSIGNED_INT, 0);
        if (state.drawn > 0 && state.lineOpacity > 0) {
            gl.disable(gl.DEPTH_TEST);
            gl.useProgram(line.made);
            gl.bindVertexArray(lineArrays);
            gl.uniformMatrix4fv(line.uniform.view, false, view);
            gl.uniform1f(line.uniform.relief, relief);
            gl.uniform2f(line.uniform.screen, size.width, size.height);
            gl.uniform1f(line.uniform.drawn, state.drawn);
            for (const [thick, paint] of [[7, [0, 0, 0, 0.3]], [3, [1, 1, 1, 1]]]) {
                gl.uniform1f(line.uniform.thick, thick);
                gl.uniform4f(line.uniform.paint, paint[0], paint[1], paint[2], paint[3] * state.lineOpacity);
                gl.drawArrays(gl.TRIANGLE_STRIP, 0, outline.count);
            }
            gl.enable(gl.DEPTH_TEST);
        }
    }

    /** Where a position of the photograph is on the canvas now, in CSS pixels. */
    function project(x, y) {
        const p = [(x - PHOTO.width / 2) * MPP, (heightAt(x, y) - BASE) * relief, (y - PHOTO.height / 2) * MPP, 1];
        const row = (r) => p.reduce((sum, v, i) => sum + v * view[i * 4 + r], 0);
        const w = row(3);
        return { x: ((row(0) / w + 1) / 2) * size.width, y: ((1 - row(1) / w) / 2) * size.height };
    }

    resize();
    return Object.freeze({ draw, project, resize, destroy: () => gl.getExtension('WEBGL_lose_context')?.loseContext() });
}
