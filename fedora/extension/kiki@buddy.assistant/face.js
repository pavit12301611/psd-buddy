// KikiFace — the kawaii cloud-spirit mascot, drawn with Cairo and animated.
// States: idle · listening · thinking · speaking · waiting · done
import GLib from 'gi://GLib';
import GObject from 'gi://GObject';
import St from 'gi://St';

const CYAN = [0.49, 0.94, 1.0];
const NAVY = [0.18, 0.165, 0.37];

function star4(cr, x, y, r) {
    cr.moveTo(x, y - r);
    cr.curveTo(x + r * 0.14, y - r * 0.14, x + r * 0.14, y - r * 0.14, x + r, y);
    cr.curveTo(x + r * 0.14, y + r * 0.14, x + r * 0.14, y + r * 0.14, x, y + r);
    cr.curveTo(x - r * 0.14, y + r * 0.14, x - r * 0.14, y + r * 0.14, x - r, y);
    cr.curveTo(x - r * 0.14, y - r * 0.14, x - r * 0.14, y - r * 0.14, x, y - r);
    cr.closePath();
}

export const KikiFace = GObject.registerClass(
class KikiFace extends St.DrawingArea {
    _init(params = {}) {
        super._init(params);
        this.state = 'idle';
        this._t = Math.random() * 10;
        this._blink = 0;
        this._nextBlink = 2 + Math.random() * 3;
        this._timer = GLib.timeout_add(GLib.PRIORITY_DEFAULT_IDLE, 33, () => {
            this._t += 0.033;
            if (this._t > this._nextBlink && this._blink === 0) {
                this._blink = 0.16;
                this._nextBlink = this._t + 2.2 + Math.random() * 3.5;
            }
            if (this._blink > 0)
                this._blink = Math.max(0, this._blink - 0.033);
            this.queue_repaint();
            return GLib.SOURCE_CONTINUE;
        });
    }

    setState(state) {
        if (this.state !== state) {
            this.state = state;
            this.queue_repaint();
        }
    }

    destroy() {
        if (this._timer) {
            GLib.source_remove(this._timer);
            this._timer = 0;
        }
        super.destroy();
    }

    vfunc_repaint() {
        const cr = this.get_context();
        const w = this.width;
        const h = this.height;
        if (!w || !h) {
            cr.$dispose();
            return;
        }
        const s = Math.min(w, h);
        const t = this._t;
        const st = this.state;

        const bob = (st === 'idle' || st === 'done')
            ? 0.012 * s * Math.sin(t * 1.7) : 0;
        const cx = w / 2;
        const cy = h / 2 + bob;
        const breathe = 1 + 0.012 * Math.sin(t * 2.1);

        // ---- soft glow behind the body
        let glow = cr.createRadialGradient(cx, cy, s * 0.1, cx, cy, s * 0.52);
        glow.addColorStopRGBA(0, CYAN[0], CYAN[1], CYAN[2], 0.35);
        glow.addColorStopRGBA(1, CYAN[0], CYAN[1], CYAN[2], 0);
        cr.setSource(glow);
        cr.arc(cx, cy, s * 0.52, 0, 2 * Math.PI);
        cr.fill();

        // ---- ground shadow
        cr.setSourceRGBA(0.1, 0.12, 0.3, 0.13);
        cr.save();
        cr.translate(cx, cy + 0.295 * s);
        cr.scale(1, 0.22);
        cr.arc(0, 0, 0.3 * s, 0, 2 * Math.PI);
        cr.restore();
        cr.fill();

        // ---- cloud body (union of same-gradient shapes)
        const bodyGrad = cr.createLinearGradient(0, cy - 0.35 * s, 0, cy + 0.32 * s);
        bodyGrad.addColorStopRGBA(0, 0.93, 0.98, 1, 1);
        bodyGrad.addColorStopRGBA(0.55, 0.72, 0.9, 1, 1);
        bodyGrad.addColorStopRGBA(1, 0.58, 0.78, 0.98, 1);
        cr.setSource(bodyGrad);
        const puff = (px, py, r) => {
            cr.save();
            cr.translate(cx + px * s, cy + py * s);
            cr.scale(breathe, breathe);
            cr.arc(0, 0, r * s, 0, 2 * Math.PI);
            cr.restore();
            cr.fill();
        };
        // bottom bean
        cr.save();
        cr.translate(cx, cy + 0.1 * s);
        cr.scale(breathe, breathe);
        cr.save();
        cr.scale(1, 0.62);
        cr.arc(0, 0, 0.34 * s, 0, 2 * Math.PI);
        cr.restore();
        cr.restore();
        cr.fill();
        puff(-0.225, 0.02, 0.185);
        puff(0, -0.115, 0.245);
        puff(0.225, 0.02, 0.185);

        // body highlight (soft, transparent-edged)
        const hi = cr.createRadialGradient(
            cx - 0.11 * s, cy - 0.17 * s, 0, cx - 0.11 * s, cy - 0.17 * s, 0.22 * s);
        hi.addColorStopRGBA(0, 1, 1, 1, 0.5);
        hi.addColorStopRGBA(1, 1, 1, 1, 0);
        cr.setSource(hi);
        cr.arc(cx - 0.11 * s, cy - 0.17 * s, 0.22 * s, 0, 2 * Math.PI);
        cr.fill();

        // ---- glowing star headset (Kiki's signature)
        cr.setSourceRGBA(CYAN[0], CYAN[1], CYAN[2], 0.95);
        cr.setLineWidth(0.038 * s);
        cr.setLineCap(1); // round
        cr.arc(cx, cy - 0.03 * s, 0.355 * s, Math.PI * 1.12, Math.PI * 1.88);
        cr.stroke();
        for (const side of [-1, 1]) { // ear cups
            cr.save();
            cr.translate(cx + side * 0.335 * s, cy - 0.005 * s);
            const cupR = cr.createRadialGradient(0, 0, 0, 0, 0, 0.085 * s);
            cupR.addColorStopRGBA(0, 0.75, 0.98, 1, 1);
            cupR.addColorStopRGBA(1, 0.36, 0.8, 0.98, 1);
            cr.setSource(cupR);
            cr.save();
            cr.scale(0.62, 1);
            cr.arc(0, 0, 0.085 * s, 0, 2 * Math.PI);
            cr.restore();
            cr.fill();
            cr.restore();
        }
        // headset sparkle
        const twinkle = 0.5 + 0.5 * Math.sin(t * 2.3);
        cr.setSourceRGBA(1, 1, 1, 0.6 + 0.4 * twinkle);
        star4(cr, cx + 0.315 * s, cy - 0.315 * s, 0.038 * s * (0.8 + 0.3 * twinkle));
        cr.fill();

        // ---- eyes
        const blinkScale = st === 'done' ? 0 : Math.max(0.08, 1 - this._blink / 0.16);
        const lookX = st === 'thinking' ? -0.018 * s : 0;
        const lookY = st === 'thinking' ? -0.02 * s : 0;
        const eyeOpen = (st === 'listening') ? 1.12 : 1;

        if (st === 'done') { // happy closed arcs ^ ^
            cr.setSourceRGBA(NAVY[0], NAVY[1], NAVY[2], 1);
            cr.setLineWidth(0.026 * s);
            for (const side of [-1, 1]) {
                cr.arc(cx + side * 0.135 * s, cy + 0.03 * s, 0.062 * s,
                    Math.PI * 1.15, Math.PI * 1.85);
                cr.stroke();
            }
        } else {
            for (const side of [-1, 1]) {
                const ex = cx + side * 0.135 * s + lookX;
                const ey = cy + 0.005 * s + lookY;
                const eyeGrad = cr.createRadialGradient(
                    ex, ey - 0.02 * s, 0, ex, ey, 0.105 * s);
                eyeGrad.addColorStopRGBA(0, 0.32, 0.3, 0.58, 1);
                eyeGrad.addColorStopRGBA(1, NAVY[0], NAVY[1], NAVY[2], 1);
                cr.setSource(eyeGrad);
                cr.save();
                cr.translate(ex, ey);
                cr.scale(eyeOpen, eyeOpen * blinkScale);
                cr.arc(0, 0, 0.082 * s, 0, 2 * Math.PI);
                cr.restore();
                cr.fill();
                // glossy highlights
                cr.setSourceRGBA(1, 1, 1, 0.95);
                cr.arc(ex - 0.027 * s, ey - 0.033 * s, 0.028 * s, 0, 2 * Math.PI);
                cr.fill();
                cr.setSourceRGBA(1, 1, 1, 0.8);
                cr.arc(ex + 0.03 * s, ey + 0.032 * s, 0.013 * s, 0, 2 * Math.PI);
                cr.fill();
            }
        }

        // ---- blush cheeks
        for (const side of [-1, 1]) {
            const bx = cx + side * 0.235 * s;
            const by = cy + 0.085 * s;
            const blush = cr.createRadialGradient(bx, by, 0, bx, by, 0.085 * s);
            blush.addColorStopRGBA(0, 1, 0.66, 0.83, 0.6);
            blush.addColorStopRGBA(1, 1, 0.66, 0.83, 0);
            cr.setSource(blush);
            cr.arc(bx, by, 0.085 * s, 0, 2 * Math.PI);
            cr.fill();
        }

        // ---- mouth
        const mx = cx + lookX * 0.5;
        const my = cy + 0.165 * s;
        cr.setSourceRGBA(NAVY[0], NAVY[1], NAVY[2], 1);
        cr.setLineCap(1);
        if (st === 'idle' || st === 'waiting') {
            cr.setLineWidth(0.02 * s);
            if (st === 'waiting') {
                cr.arc(mx, my + 0.045 * s, 0.05 * s, Math.PI * 1.2, Math.PI * 1.8);
            } else {
                cr.arc(mx, my - 0.012 * s, 0.055 * s, Math.PI * 0.18, Math.PI * 0.82);
            }
            cr.stroke();
        } else if (st === 'thinking') {
            // three bobbing dots
            for (let i = -1; i <= 1; i++) {
                const dy = 0.012 * s * Math.sin(t * 4 + i * 1.2);
                cr.arc(mx + i * 0.055 * s, my + dy, 0.014 * s, 0, 2 * Math.PI);
                cr.fill();
            }
        } else if (st === 'listening') {
            // little "o"
            cr.save();
            cr.translate(mx, my);
            cr.scale(1, 1.15);
            cr.arc(0, 0, 0.032 * s, 0, 2 * Math.PI);
            cr.restore();
            cr.fill();
            cr.setSourceRGBA(1, 0.55, 0.7, 0.9);
            cr.arc(mx, my + 0.014 * s, 0.016 * s, 0, 2 * Math.PI);
            cr.fill();
        } else if (st === 'speaking') {
            const open = 0.45 + 0.55 * Math.abs(Math.sin(t * 9));
            cr.save();
            cr.translate(mx, my);
            cr.scale(1, open);
            cr.arc(0, 0, 0.048 * s, 0, 2 * Math.PI);
            cr.restore();
            cr.fill();
            cr.setSourceRGBA(1, 0.55, 0.7, 0.95);
            cr.save();
            cr.translate(mx, my + 0.02 * s * open);
            cr.scale(1, open);
            cr.arc(0, 0, 0.022 * s, 0, 2 * Math.PI);
            cr.restore();
            cr.fill();
        }

        // ---- sound waves (listening / speaking)
        if (st === 'listening' || st === 'speaking') {
            const amp = st === 'listening'
                ? 0.6 + 0.4 * Math.sin(t * 6) : 0.5 + 0.5 * Math.abs(Math.sin(t * 8));
            for (const side of [-1, 1]) {
                for (let i = 0; i < 3; i++) {
                    cr.setSourceRGBA(CYAN[0], CYAN[1], CYAN[2],
                        (0.65 - i * 0.16) * amp + 0.12);
                    cr.setLineWidth(0.016 * s);
                    const r = (0.42 + i * 0.065) * s;
                    const spread = Math.PI * (0.22 + 0.05 * amp);
                    const mid = side < 0 ? Math.PI : 0;
                    cr.arc(cx, cy, r, mid - spread, mid + spread);
                    cr.stroke();
                }
            }
        }

        // ---- waiting: tiny sweat drop
        if (st === 'waiting') {
            const dy = (t * 0.2) % 1;
            cr.setSourceRGBA(0.55, 0.85, 1, 0.9 - 0.6 * dy);
            cr.save();
            cr.translate(cx + 0.315 * s, cy - 0.13 * s + dy * 0.12 * s);
            cr.scale(0.7, 1);
            cr.arc(0, 0, 0.022 * s, 0, 2 * Math.PI);
            cr.restore();
            cr.fill();
        }

        // ---- orbiting sparkles
        const sparkles = [
            [-0.38, -0.3, 0.7], [0.41, 0.18, 0.55], [-0.32, 0.3, 0.45], [0.36, -0.22, 0.6],
        ];
        for (let i = 0; i < sparkles.length; i++) {
            const [px, py, base] = sparkles[i];
            const phase = t * 1.8 + i * 1.7;
            const alpha = 0.25 + 0.5 * (0.5 + 0.5 * Math.sin(phase));
            const r = base * 0.05 * s * (0.7 + 0.35 * (0.5 + 0.5 * Math.sin(phase)));
            cr.setSourceRGBA(1, 1, 1, alpha);
            star4(cr, cx + px * s, cy + py * s + bob * 2, r);
            cr.fill();
        }

        cr.$dispose();
    }
});
