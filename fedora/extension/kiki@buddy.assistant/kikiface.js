// KikiFace — the phone app's mascot, rendered on GNOME Shell.
// The SVGs in faces/ are converted 1:1 from the phone's bubble_face_* and
// emote_* vector drawables, so this IS the same Kiki — states swap the face
// exactly like the Android bubble, with the voice-wave arcs (ArcView) and a
// gentle floating bob on top. Themes swap in their own faces (DOOM mask,
// IRON MAN helmet) and wave colors without touching states.
import GLib from 'gi://GLib';
import Gio from 'gi://Gio';
import GObject from 'gi://GObject';
import St from 'gi://St';

// state → the phone's bubble face drawable (fallback: emote variants)
const FACE_FOR = {
    idle: 'bubble_face',
    greeting: 'emote_wave',
    listening: 'bubble_face_listening',
    thinking: 'bubble_face_thinking',
    working: 'bubble_face_building',
    speaking: 'bubble_face_speaking',
    waiting: 'bubble_face_paused',
    done: 'bubble_face_fired',
    love: 'bubble_face_love',
    brace: 'bubble_face_brace',
    celebration: 'emote_celebration',
    sleepy: 'emote_sleepy',
    sad: 'emote_sad',
    sparkle: 'emote_sparkle',
    excited: 'emote_excited',
};

// theme → themed faces (calm vs powered-up)
const THEME_FACES = {
    doom: {calm: 'doom_face.png', active: 'doom_face_glow.png'},
    ironman: {calm: 'ironman_face.png', active: 'ironman_face_glow.png'},
    captain: {calm: 'captain_face.png', active: 'captain_face_glow.png'},
    thor: {calm: 'thor_face.png', active: 'thor_face_glow.png'},
    spiderman: {calm: 'spider_face.png', active: 'spider_face_glow.png'},
    loki: {calm: 'loki_face.png', active: 'loki_face_glow.png'},
    hulk: {calm: 'hulk_face.png', active: 'hulk_face_glow.png'},
    panther: {calm: 'panther_face.png', active: 'panther_face_glow.png'},
};

// theme → voice-wave arc color
const THEME_WAVES = {
    doom: [0.35, 0.85, 0.50],
    ironman: [0.55, 0.90, 1.00],
    captain: [0.42, 0.56, 0.88],
    thor: [0.85, 0.68, 0.35],
    spiderman: [0.90, 0.32, 0.28],
    loki: [0.32, 0.78, 0.42],
    hulk: [0.42, 0.82, 0.32],
    panther: [0.66, 0.44, 0.92],
};

const WAVES = new Set(['listening', 'speaking']);

// The voice-wave arcs layer (the phone's ArcView), drawn behind the face.
const WavesArea = GObject.registerClass(
class WavesArea extends St.DrawingArea {
    vfunc_repaint() {
        const cr = this.get_context();
        const w = this.width;
        const h = this.height;
        const s = Math.min(w, h);
        const t = this._t ?? 0;
        const amp = 0.55 + 0.45 * Math.abs(Math.sin(t * 6));
        const [r, g, b] = this._rgb ?? [0.22, 0.74, 0.97];
        for (const side of [-1, 1]) {
            for (let i = 0; i < 3; i++) {
                cr.setSourceRGBA(r, g, b, (0.6 - i * 0.15) * amp + 0.1);
                cr.setLineWidth(0.02 * s);
                cr.setLineCap(1);
                const rad = (0.42 + i * 0.075) * s;
                const spread = Math.PI * (0.2 + 0.06 * amp);
                const mid = side < 0 ? Math.PI : 0;
                cr.arc(w / 2, h / 2, rad, mid - spread, mid + spread);
                cr.stroke();
            }
        }
        cr.$dispose();
    }
});

export const KikiFace = GObject.registerClass(
class KikiFace extends St.Widget {
    _init(params = {}) {
        const size = params.width ?? 64;
        super._init({width: size, height: size, reactive: false, track_hover: false});
        this._size = size;
        this.state = 'idle';
        this._t = Math.random() * 10;
        this._dir = null;
        this._theme = null;
        this.add_style_class_name('kiki-face');

        // voice-wave arcs behind the face (the phone's ArcView)
        this._waves = new WavesArea({width: size, height: size});
        this.add_child(this._waves);
        this._waves.set_position(0, 0);

        // the mascot itself (the phone's face drawable, as SVG)
        this._icon = new St.Icon({icon_size: size, reactive: false});
        this.add_child(this._icon);
        this._icon.set_position(0, 0);
        this._applyFace();

        this._timer = GLib.timeout_add(GLib.PRIORITY_DEFAULT_IDLE, 33, () => {
            this._t += 0.033;
            const bob = (this.state === 'idle' || this.state === 'done' || this.state === 'love')
                ? Math.round(0.025 * this._size * Math.sin(this._t * 1.9)) : 0;
            this._icon.set_position(0, bob);
            if (WAVES.has(this.state)) {
                this._waves.visible = true;
                this._waves._t = this._t;
                this._waves.queue_repaint();
            } else {
                this._waves.visible = false;
            }
            return GLib.SOURCE_CONTINUE;
        });
    }

    /** Where the converted face SVGs live (…/kiki@buddy.assistant/faces). */
    setFacesDir(dir) {
        this._dir = dir;
        this._applyFace();
    }

    setState(state) {
        if (this.state !== state) {
            this.state = state;
            this._applyFace();
        }
    }

    setTheme(name) {
        this._theme = name || null;
        this._waves._rgb = THEME_WAVES[name] ?? null;
        this._waves.queue_repaint();
        this._applyFace();
    }

    _applyFace() {
        let name = FACE_FOR[this.state] ?? 'bubble_face';
        if (this._theme && THEME_FACES[this._theme]) {
            const active = ['thinking', 'working', 'speaking', 'listening',
                'done', 'excited', 'celebration', 'waiting'].includes(this.state);
            name = THEME_FACES[this._theme][active ? 'active' : 'calm'];
        }
        const file = n => `${n}${n.includes('.') ? '' : '.svg'}`;
        let path = this._dir ? `${this._dir}/${file(name)}` : null;
        if (!path || !GLib.file_test(path, GLib.FileTest.EXISTS)) {
            // themed face missing on disk — fall back to the default face
            name = FACE_FOR[this.state] ?? 'bubble_face';
            path = this._dir ? `${this._dir}/${file(name)}` : null;
        }
        if (path && GLib.file_test(path, GLib.FileTest.EXISTS))
            this._icon.gicon = new Gio.FileIcon({file: Gio.File.new_for_path(path)});
    }

    destroy() {
        if (this._timer) {
            GLib.source_remove(this._timer);
            this._timer = 0;
        }
        super.destroy();
    }
});
