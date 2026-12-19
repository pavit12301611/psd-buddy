// Kiki — laptop assistant extension for GNOME Shell (Fedora Workstation 45+).
// A cute floating cloud-spirit that can actually run your desktop: chat, voice,
// windows, apps, screenshots, files — through the kikid brain daemon.
import Clutter from 'gi://Clutter';
import Gio from 'gi://Gio';
import GLib from 'gi://GLib';
import GObject from 'gi://GObject';
import Meta from 'gi://Meta';
import Shell from 'gi://Shell';
import St from 'gi://St';

import {Extension, gettext as _} from 'resource:///org/gnome/shell/extensions/extension.js';
import * as Main from 'resource:///org/gnome/shell/ui/main.js';
import * as ModalDialog from 'resource:///org/gnome/shell/ui/modalDialog.js';
import * as PanelMenu from 'resource:///org/gnome/shell/ui/panelMenu.js';
import * as PopupMenu from 'resource:///org/gnome/shell/ui/popupMenu.js';

import {KikiFace} from './kikiface.js';

// ---- compat: GNOME 51 removed St.BoxLayout's 'vertical' construct property
// in favor of 'orientation'; older shells (45-50) only have 'vertical'.
// Probe once at runtime so both worlds work.
let _boxMode = null;

function vbox(params = {}) {
    return _box(true, params);
}

function hbox(params = {}) {
    return _box(false, params);
}

function _box(vertical, params) {
    if (_boxMode === null) {
        try {
            const probe = new St.BoxLayout({vertical: true});
            probe.destroy();
            _boxMode = 'vertical';
        } catch (e) {
            _boxMode = 'orientation';
        }
    }
    if (_boxMode === 'vertical')
        return new St.BoxLayout({...params, vertical});
    const orient = St.Orientation ?? Clutter.Orientation ?? {HORIZONTAL: 0, VERTICAL: 1};
    return new St.BoxLayout({
        ...params,
        orientation: vertical ? orient.VERTICAL : orient.HORIZONTAL,
    });
}

const STATE_TEXT = {
    idle: 'here with you',
    listening: 'listening…',
    thinking: 'thinking…',
    working: 'working on it…',
    speaking: 'speaking…',
    waiting: 'waiting for you',
    done: 'all done!',
};

const SHELL_XML = `
<node>
  <interface name="org.kiki.Shell">
    <method name="Ping"><arg type="s" name="reply" direction="out"/></method>
    <method name="Notify">
      <arg type="s" name="title" direction="in"/><arg type="s" name="body" direction="in"/>
    </method>
    <method name="SetState"><arg type="s" name="state" direction="in"/></method>
    <method name="PushMessage">
      <arg type="s" name="role" direction="in"/><arg type="s" name="text" direction="in"/>
    </method>
    <method name="GetWindows"><arg type="s" name="json" direction="out"/></method>
    <method name="GetForeground"><arg type="s" name="json" direction="out"/></method>
    <method name="RoutePid"><arg type="s" name="pid" direction="in"/></method>
    <method name="RouteApp"><arg type="s" name="app" direction="in"/></method>
    <method name="BackgroundMode"><arg type="s" name="on" direction="in"/></method>
    <method name="FocusWindow">
      <arg type="s" name="id" direction="in"/><arg type="b" name="ok" direction="out"/>
    </method>
    <method name="CloseWindow">
      <arg type="s" name="id" direction="in"/><arg type="b" name="ok" direction="out"/>
    </method>
    <method name="MinimizeWindow">
      <arg type="s" name="id" direction="in"/><arg type="b" name="ok" direction="out"/>
    </method>
    <method name="MaximizeWindow">
      <arg type="s" name="id" direction="in"/><arg type="b" name="ok" direction="out"/>
    </method>
    <method name="ListApps"><arg type="s" name="json" direction="out"/></method>
    <method name="OpenApp">
      <arg type="s" name="id" direction="in"/><arg type="b" name="ok" direction="out"/>
    </method>
    <method name="Confirm">
      <arg type="s" name="id" direction="in"/><arg type="s" name="message" direction="in"/>
      <arg type="b" name="ok" direction="out"/>
    </method>
    <method name="Ask">
      <arg type="s" name="id" direction="in"/><arg type="s" name="question" direction="in"/>
      <arg type="s" name="optionsJson" direction="in"/><arg type="s" name="choice" direction="out"/>
    </method>
    <method name="OpenChat"/>
  </interface>
</node>`;

// ------------------------------------------------------------------ helpers
function windowsJson() {
    // ALL windows, not just NORMAL-tab ones — Wayland-native apps (PWAs like
    // Agent Mode) were invisible before (audit F3/P0-2).
    const list = [];
    const seen = new Set();
    for (const kind of [Meta.TabList.ALL, Meta.TabList.NORMAL]) {
        let tabList = [];
        try { tabList = global.display.get_tab_list(kind, null); } catch (e) { continue; }
        for (const win of tabList) {
            const id = String(win.get_id());
            if (seen.has(id))
                continue;
            seen.add(id);
            const rect = win.get_frame_rect();
            let ws = -1;
            try { ws = win.get_workspace() ? win.get_workspace().index() : -1; } catch (e) {}
            let isWayland = false;
            try { isWayland = win.get_client_type() === Meta.WindowClientType.WAYLAND; } catch (e) {}
            let appId = '';
            try { appId = win.get_gtk_application_id ? (win.get_gtk_application_id() ?? '') : ''; } catch (e) {}
            list.push({
                id,
                app: win.get_wm_class() ?? '?',
                app_id: appId,
                title: win.get_title() ?? '',
                pid: win.get_pid ? (win.get_pid() || 0) : 0,
                workspace: ws,
                x: rect.x, y: rect.y, w: rect.width, h: rect.height,
                focused: win.has_focus(),
                minimized: win.minimized,
                is_wayland: isWayland,
            });
        }
    }
    return JSON.stringify(list);
}

function windowById(id) {
    for (const kind of [Meta.TabList.ALL, Meta.TabList.NORMAL]) {
        let tabList = [];
        try { tabList = global.display.get_tab_list(kind, null); } catch (e) { continue; }
        const hit = tabList.find(w => String(w.get_id()) === id);
        if (hit)
            return hit;
    }
    return null;
}

function appsJson() {
    const appSystem = Shell.AppSystem.get_default();
    const apps = appSystem.get_installed()
        .filter(a => a.should_show())
        .map(a => a.get_id());
    return JSON.stringify(apps.slice(0, 250));
}

function findApp(idOrName) {
    const appSystem = Shell.AppSystem.get_default();
    const needle = idOrName.toLowerCase();
    let app = appSystem.lookup_app(idOrName);
    if (app)
        return app;
    return appSystem.get_installed().find(a =>
        a.get_id().toLowerCase().includes(needle) ||
        (a.get_name() ?? '').toLowerCase().includes(needle)) ?? null;
}

// ------------------------------------------------------------------ panel
const KikiIndicator = GObject.registerClass(
class KikiIndicator extends PanelMenu.Button {
    _init(extension) {
        super._init(0.5, 'Kiki', false);
        this._ext = extension;
        this._face = new KikiFace({width: 25, height: 25});
        this._face.setFacesDir(extension._facesDir);
        this.add_child(this._face);
        this._buildMenu();
    }

    _buildMenu() {
        const root = this._root = vbox({
            style_class: 'kiki-menu',
            x_expand: true, y_expand: true,
        });

        // header: face + name + status pill + just 2 buttons (always fits)
        const header = new St.BoxLayout({style_class: 'kiki-header', x_expand: true});
        this._headerFace = new KikiFace({width: 46, height: 46});
        this._headerFace.setFacesDir(this._ext._facesDir);
        header.add_child(this._headerFace);
        const titleBox = vbox({
            x_expand: true, y_align: Clutter.ActorAlign.CENTER,
            style_class: 'kiki-title-box',
        });
        const titleRow = new St.BoxLayout({x_expand: true});
        titleRow.add_child(new St.Label({
            text: 'Kiki', style_class: 'kiki-title', y_align: Clutter.ActorAlign.CENTER,
        }));
        this._pill = new St.Label({
            text: '☁️ here with you', style_class: 'kiki-pill',
            y_align: Clutter.ActorAlign.CENTER,
        });
        titleRow.add_child(this._pill);
        titleBox.add_child(titleRow);
        this._subtitle = new St.Label({
            text: 'your laptop bestie 💜',
            style_class: 'kiki-subtitle',
        });
        titleBox.add_child(this._subtitle);
        header.add_child(titleBox);
        const tool = (label, cb) => {
            const btn = new St.Button({label, style_class: 'kiki-tool', can_focus: true});
            btn.connect('clicked', cb);
            return btn;
        };
        const plusBtn = tool('＋', () => {
            this._actions.visible = !this._actions.visible;
        });
        header.add_child(plusBtn);
        header.add_child(tool('⚙️', () => { this.menu.close(); this._ext.openPreferences(); }));
        root.add_child(header);

        // ＋ Quick Actions — one-tap power commands (hidden until ＋ pressed)
        this._actions = _box(true, {visible: false, style_class: 'kiki-tools', x_expand: true});
        const actionRow = (pairs) => {
            const row = new St.BoxLayout({x_expand: true, x_align: Clutter.ActorAlign.CENTER});
            for (const [label, cmd] of pairs) {
                const b = new St.Button({
                    label, style_class: 'kiki-modepill', can_focus: true, x_expand: true,
                });
                b.connect('clicked', () => {
                    this._actions.visible = false;
                    if (typeof cmd === 'function') cmd();
                    else this._sendText(cmd);
                });
                row.add_child(b);
            }
            return row;
        };
        this._actions.add_child(actionRow([
            ['✨ New', () => this._newChat()],
            ['📋 Brief', 'brief'],
            ['📸 Screen', "Look at my screen and tell me what I'm working on."],
            ['❓ Help', 'help'],
        ]));
        this._actions.add_child(actionRow([
            ['🤖 Models', 'ask all ek line me batao tum kaun ho'],
            ['🧹 RAM', 'unload models'],
            ['📁 Files', 'open downloads'],
            ['🎵 Play', 'play'],
        ]));
        root.add_child(this._actions);

        // mode toggles — LABELED pills you can actually read and press
        const modesRow = new St.BoxLayout({
            style_class: 'kiki-tools', x_expand: true,
            x_align: Clutter.ActorAlign.CENTER,
        });
        const modeBtn = (label, cb) => {
            const btn = new St.Button({
                label, style_class: 'kiki-modepill', can_focus: true, x_expand: true,
            });
            btn.connect('clicked', cb);
            return btn;
        };
        this._bgBtn = modeBtn('🌙 Background', () => {
            this._ext._bgMode = this._ext._bgMode === false;
            this._bgBtn.opacity = this._ext._bgMode ? 255 : 120;
            this._ext.daemonCall('SetConfig', new GLib.Variant('(s)',
                [JSON.stringify({background_mode: this._ext._bgMode})]), () => {});
            this._addBubble('kiki', this._ext._bgMode
                ? '🌙 Background mode ON — mera kaam alag inactive workspace me hoga, tumhe disturb nahi karungi!'
                : '☀️ Background mode OFF — ab kaam tumhare saamne wale screen par hoga.');
        });
        this._bgBtn.opacity = this._ext._bgMode === false ? 120 : 255;
        modesRow.add_child(this._bgBtn);
        this._localBtn = modeBtn('🦙 Local AI', () => {
            this._ext.daemonCall('ToggleLocal', new GLib.Variant('(s)', ['toggle']), reply => {
                const on = reply === 'local';
                this._localBtn.opacity = on ? 255 : 120;
                this._addBubble('kiki', on
                    ? '🦙 LOCAL mode — ab main local models se chalungi: free + private + offline!'
                    : '☁️ CLOUD mode — ab main free cloud models se chalungi.');
            });
        });
        this._localBtn.opacity = 120;
        modesRow.add_child(this._localBtn);
        this._ext.daemonCall('GetConfig', null, reply => {
            try {
                const cfg = JSON.parse(reply) || {};
                this._applyTheme(cfg.theme || 'kiki');
                if (cfg.bg_workspace != null)
                    this._ext._bgWsTarget = cfg.bg_workspace >= 0 ? cfg.bg_workspace : null;
            } catch (e) {
                this._applyTheme('kiki');
            }
        });
        if (this.menu) {
            // settings se theme badle to menu khulte hi refresh
            this.menu.connect('open-state-changed', (m, open) => {
                if (!open)
                    return;
                this._ext.daemonCall('GetConfig', null, reply => {
                    try { this._applyTheme((JSON.parse(reply) || {}).theme || 'kiki'); }
                    catch (e) {}
                });
            });
        }
        this._ext.daemonCall('ToggleLocal', new GLib.Variant('(s)', ['status']), reply => {
            if (this._localBtn && reply === 'local')
                this._localBtn.opacity = 255;
        });
        modesRow.add_child(modeBtn('🧠 Connect', () => {
            this.menu.close();
            this._ext.openConnect();
        }));
        root.add_child(modesRow);

        // chat log
        this._chatBox = vbox({style_class: 'kiki-chat'});
        const scroll = new St.ScrollView({
            style_class: 'kiki-chat-scroll', x_expand: true, y_expand: true,
        });
        scroll.set_policy(St.PolicyType.NEVER, St.PolicyType.AUTOMATIC);
        if (scroll.set_child)
            scroll.set_child(this._chatBox);
        else
            scroll.add_actor(this._chatBox);
        this._scroll = scroll;
        root.add_child(scroll);

        // hero chips — the phone home banner: ☀️ Brief Me · 🎙️ Talk Live · 📅 Planner & Habits
        const actions = new St.BoxLayout({style_class: 'kiki-actions', x_expand: true});
        const mk = (label, style, cb) => {
            const btn = new St.Button({
                label, style_class: `kiki-chip ${style}`,
                x_expand: true, can_focus: true,
            });
            btn.connect('clicked', cb);
            return btn;
        };
        actions.add_child(mk('☀️ Brief Me', 'kiki-chip-blue', () => {
            this._call('Brief');
            this.menu.close();
        }));
        actions.add_child(mk('🎙️ Talk Live', 'kiki-chip-pink', () => {
            this._addBubble('kiki', '🎙️ Live Talk is on — say something! (say "bye Kiki" to stop)');
            this._call('Talk');
            this.menu.close();
        }));
        actions.add_child(mk('📅 Planner', 'kiki-chip-lilac', () => {
            this.menu.close();
            this._ext.openHub();
        }));
        actions.add_child(mk('👁️ Screen', 'kiki-chip-green', () => {
            this._sendText('Look at my screen right now (read_screen + screenshot) and tell me what I\'m working on.');
        }));
        root.add_child(actions);

        // entry row — the phone panel: paste · mic · send(↑)
        const entryRow = new St.BoxLayout({style_class: 'kiki-entry-row', x_expand: true});
        this._entry = new St.Entry({
            hint_text: 'Ask Kiki anything…',
            style_class: 'kiki-entry', x_expand: true, can_focus: true,
        });
        this._entry.clutter_text.connect('activate', () => this._send());
        entryRow.add_child(this._entry);
        const paste = new St.Button({label: '📋', style_class: 'kiki-iconbtn', can_focus: true});
        paste.connect('clicked', () => {
            St.Clipboard.get_default().get_text(St.ClipboardType.CLIPBOARD, (_c, text) => {
                if (text)
                    this._entry.set_text(text);
            });
        });
        entryRow.add_child(paste);
        const mic = new St.Button({label: '🎙️', style_class: 'kiki-iconbtn', can_focus: true});
        mic.connect('clicked', () => {
            this._addBubble('kiki', '🎙️ Live Talk is on — say something! (say "bye Kiki" to stop)');
            this._call('Talk');
            this.menu.close();
        });
        entryRow.add_child(mic);
        const send = new St.Button({label: '↑', style_class: 'kiki-send', can_focus: true});
        send.connect('clicked', () => this._send());
        this._stopBtn = new St.Button({label: '⏹', style_class: 'kiki-stop', can_focus: true});
        this._stopBtn.connect('clicked', () => {
            this._ext.daemonCall('Stop', null, () => {});
            this._removeTyping();
            this.setState('idle');
        });
        this._stopBtn.visible = false;
        entryRow.add_child(this._stopBtn);
        entryRow.add_child(send);
        root.add_child(entryRow);

        this.menu.box.add_child(root);
        this._addBubble('kiki', 'Hi! I\'m Kiki ☁️ Your laptop is mine to command now — apps, windows, files, your day… just ask! 💙');
    }

    _applyTheme(name) {
        const themes = {
            'doom': {cls: 'kiki-theme-doom', pill: '⚔️ Doom', sub: "Doom's assistant 🟢"},
            'doom-soft': {cls: 'kiki-theme-doom', pill: '⚔️ Doom', sub: "Doom's assistant 🟢"},
            'ironman': {cls: 'kiki-theme-ironman', pill: '🤖 Stark', sub: "Stark's right-hand 🦾"},
            'captain': {cls: 'kiki-theme-captain', pill: '🛡️ Cap', sub: "Cap's teammate 🛡️"},
            'thor': {cls: 'kiki-theme-thor', pill: '⚡ Thor', sub: "Thor's ally ⚡"},
            'spiderman': {cls: 'kiki-theme-spiderman', pill: '🕸️ Spidey', sub: "Spidey's buddy 🕸️"},
            'loki': {cls: 'kiki-theme-loki', pill: '🐍 Loki', sub: "Loki's little schemer 🍏"},
            'hulk': {cls: 'kiki-theme-hulk', pill: '💪 Hulk', sub: "Hulk's sidekick 💚"},
            'panther': {cls: 'kiki-theme-panther', pill: '🐾 Panther', sub: "Panther's scout 🟣"},
        };
        this._theme = name || 'kiki';
        const root = this._root;
        if (!root)
            return;
        for (const cls of ['kiki-theme-doom', 'kiki-theme-ironman', 'kiki-theme-captain',
            'kiki-theme-thor', 'kiki-theme-spiderman', 'kiki-theme-loki',
            'kiki-theme-hulk', 'kiki-theme-panther'])
            root.remove_style_class_name(cls);
        const meta = themes[this._theme] ?? null;
        if (meta?.cls)
            root.add_style_class_name(meta.cls);
        if (this._subtitle)
            this._subtitle.text = meta?.sub ?? 'your laptop bestie 💜';
        if (this._pill)
            this._pill.text = meta?.pill ?? '☁️ here with you';
        const t = meta?.cls ? this._theme.replace('-soft', '') : null;
        if (this._face)
            this._face.setTheme(t);
        if (this._headerFace)
            this._headerFace.setTheme(t);
    }

    _send() {
        const text = this._entry.get_text().trim();
        if (!text)
            return;
        this._entry.set_text('');
        this._sendText(text);
    }

    _sendText(text) {
        const now = GLib.get_monotonic_time();
        if (this._lastSend && this._lastSend.text === text && now - this._lastSend.t < 1500000)
            return; // identical text within 1.5s = key auto-repeat, not a second command
        this._lastSend = {text, t: now};
        this._ext._localEcho = {text, t: now};   // must live on the EXTENSION —
        this._localEcho = {text, t: now};        // _onPush runs there, not here
        this.menu.close();
        this._addBubble('user', text);
        this._showTyping();
        this._ext.setState('thinking');
        if (this._stopBtn)
            this._stopBtn.visible = true;
        this._ext.daemonCall('SendMessage', new GLib.Variant('(s)', [text]), reply => {
            this._removeTyping();
            if (this._stopBtn)
                this._stopBtn.visible = false;
            if (reply !== null) {
                this._addBubble('kiki', reply);
                this._ext.setState('idle');
            } else {
                this._addBubble('kiki', '💔 I can\'t reach my brain (kikid). Open a terminal and run: systemctl --user restart kiki');
                this._ext.setState('idle');
            }
        });
    }

    _showTyping() {
        this._removeTyping();
        const row = new St.BoxLayout({
            x_expand: true,
            x_align: Clutter.ActorAlign.START,
        });
        const bubble = new St.Label({
            text: '💭 Kiki soch rahi hai…',
            style_class: 'kiki-bubble kiki-typing',
        });
        bubble.clutter_text.line_wrap = true;
        bubble.clutter_text.line_wrap_mode = 2;
        row.add_child(bubble);
        row._kikiRole = 'typing';
        row._kikiText = '__typing__';
        this._chatBox.add_child(row);
        this._typingRow = row;
        GLib.idle_add(GLib.PRIORITY_DEFAULT, () => {
            const adj = this._scroll.vscroll.adjustment;
            adj.value = adj.upper;
            return GLib.SOURCE_REMOVE;
        });
    }

    _removeTyping() {
        if (this._typingRow) {
            this._chatBox.remove_child(this._typingRow);
            this._typingRow.destroy();
            this._typingRow = null;
        }
    }

    _call(method) {
        this._ext.daemonCall(method, null, () => {});
    }

    _newChat() {
        KikiDialog.options(
            'Start a new chat?',
            'A fresh conversation with new memory. Kiki keeps everything she knows about you — unless you ask her to forget it.',
            ['🧹  New chat', '🪥  New chat & forget me']).then(choice => {
            if (!choice)
                return;
            const forget = choice.includes('forget');
            this._ext.daemonCall('NewChat', new GLib.Variant('(b)', [forget]), reply => {
                while (this._chatBox.get_first_child())
                    this._chatBox.remove_child(this._chatBox.get_first_child());
                this._addBubble('kiki', reply ?? '🧹 Fresh chat — what are we doing today?');
            });
        });
    }

    _addBubble(role, text) {
        // dedupe: the daemon also pushes replies it returns
        const last = this._chatBox.get_last_child();
        if (last && last._kikiRole === role && last._kikiText === text)
            return;
        const row = new St.BoxLayout({
            x_expand: true,
            x_align: role === 'user' ? Clutter.ActorAlign.END : Clutter.ActorAlign.START,
        });
        const isStep = role === 'step';
        const bubble = new St.Label({
            text,
            style_class: 'kiki-bubble ' + (role === 'user' ? 'kiki-bubble-user'
                : isStep ? 'kiki-bubble-step' : 'kiki-bubble-kiki'),
        });
        bubble.clutter_text.line_wrap = true;
        bubble.clutter_text.line_wrap_mode = 2; // word char
        bubble.clutter_text.ellipsize = 0;
        row.add_child(bubble);
        row._kikiRole = role;
        row._kikiText = text;
        this._chatBox.add_child(row);
        if (isStep) {
            // keep only the latest step lines — they're live, not history
            const steps = this._chatBox.get_children().filter(c => c._kikiRole === 'step');
            while (steps.length > 8) {
                const old = steps.shift();
                this._chatBox.remove_child(old);
                old.destroy();
            }
        }
        GLib.idle_add(GLib.PRIORITY_DEFAULT, () => {
            const adj = this._scroll.vscroll.adjustment;
            adj.value = adj.upper;
            return GLib.SOURCE_REMOVE;
        });
    }

    setState(state) {
        this._face.setState(state);
        this._headerFace.setState(state);
        this._pill.text = `☁️ ${STATE_TEXT[state] ?? state}`;
        if (this._stopBtn)
            this._stopBtn.visible = state === 'thinking' || state === 'working';
    }

    destroy() {
        this._face.destroy();
        this._headerFace.destroy();
        super.destroy();
    }
});

// ------------------------------------------------------------------ dialog
class KikiDialog {
    static confirm(message) {
        return new Promise(resolve => {
            const dialog = new ModalDialog.ModalDialog({styleClass: 'kiki-dialog'});
            const box = vbox({style_class: 'kiki-dialog-box'});
            box.add_child(new St.Label({
                text: 'Kiki wants to do this:', style_class: 'kiki-dialog-title',
            }));
            const body = new St.Label({text: message, style_class: 'kiki-dialog-body'});
            body.clutter_text.line_wrap = true;
            box.add_child(body);
            dialog.contentLayout.add_child(box);
            dialog.setButtons([
                {
                    label: '✕ Deny', key: Clutter.KEY_Escape,
                    action: () => { dialog.close(); resolve(false); },
                },
                {
                    label: '✓ Approve', key: Clutter.KEY_Return,
                    action: () => { dialog.close(); resolve(true); },
                    default: true,
                },
            ]);
            dialog.open();
        });
    }

    static ask(question, options) {
        return new Promise(resolve => {
            const dialog = new ModalDialog.ModalDialog({styleClass: 'kiki-dialog'});
            const box = vbox({style_class: 'kiki-dialog-box'});
            const q = new St.Label({text: question, style_class: 'kiki-dialog-title'});
            q.clutter_text.line_wrap = true;
            box.add_child(q);
            dialog.contentLayout.add_child(box);
            dialog.setButtons(options.slice(0, 4).map((option, i) => ({
                label: option,
                key: Clutter.KEY_1 + i,
                action: () => { dialog.close(); resolve(option); },
            })));
            dialog.open();
        });
    }

    static options(title, subtitle, choices) {
        return new Promise(resolve => {
            const dialog = new ModalDialog.ModalDialog({styleClass: 'kiki-dialog'});
            const box = vbox({style_class: 'kiki-dialog-box'});
            const q = new St.Label({text: title, style_class: 'kiki-dialog-title'});
            q.clutter_text.line_wrap = true;
            box.add_child(q);
            const s = new St.Label({text: subtitle, style_class: 'kiki-dialog-body'});
            s.clutter_text.line_wrap = true;
            box.add_child(s);
            dialog.contentLayout.add_child(box);
            const buttons = choices.map((choice, i) => ({
                label: choice,
                key: Clutter.KEY_1 + i,
                action: () => { dialog.close(); resolve(choice); },
            }));
            buttons.push({
                label: '✕ Cancel', key: Clutter.KEY_Escape,
                action: () => { dialog.close(); resolve(null); },
            });
            dialog.setButtons(buttons);
            dialog.open();
        });
    }
}

// ------------------------------------------------------------------ extension
export default class KikiExtension extends Extension {
    enable() {
        this._settings = this.getSettings();
        this._state = 'idle';
        this._facesDir = GLib.build_filenamev([this.dir.get_path(), 'faces']);

        // panel indicator
        this._indicator = new KikiIndicator(this);
        Main.panel.addToStatusArea(this.uuid, this._indicator);

        // D-Bus: export org.kiki.Shell for the brain daemon
        this._impl = this._makeShellImpl();
        this._dbus = Gio.DBusExportedObject.wrapJSObject(SHELL_XML, this._impl);
        this._dbus.export(Gio.DBus.session, '/org/kiki/Shell');
        this._owner = Gio.bus_own_name(
            Gio.BusType.SESSION, 'org.kiki.Shell',
            Gio.BusNameOwnerFlags.NONE, null, null, null);

        // live signals from the daemon
        this._sub = Gio.DBus.session.signal_subscribe(
            'org.kiki.Assistant', 'org.kiki.Assistant', null,
            '/org/kiki/Assistant', null, Gio.DBusSignalFlags.NONE,
            (conn, sender, path, iface, member, params) => {
                const [a, b] = params.deep_unpack();
                if (member === 'Message')
                    this._onPush(a, b);
                else if (member === 'State')
                    this.setState(a);
            });

        // nudge the daemon if it's asleep
        this.daemonCall('Ping', null, reply => {
            if (reply === null)
                GLib.timeout_add_seconds(GLib.PRIORITY_DEFAULT, 2, () => {
                    this._startDaemon();
                    return GLib.SOURCE_REMOVE;
                });
        });
    }

    disable() {
        if (this._sub) {
            Gio.DBus.session.signal_unsubscribe(this._sub);
            this._sub = 0;
        }
        if (this._dbus) {
            this._dbus.unexport();
            this._dbus = null;
        }
        if (this._owner) {
            Gio.bus_unown_name(this._owner);
            this._owner = 0;
        }
        if (this._indicator) {
            this._indicator.destroy();
            this._indicator = null;
        }
    }

    // ---- background workspace routing (Background Mode)
    _ensureBgWatch() {
        if (this._winCreatedId)
            return;
        this._bgPids = new Set();
        this._bgApps = new Set();
        this._winCreatedId = global.display.connect('window-created', (_d, win) => {
            GLib.idle_add(GLib.PRIORITY_DEFAULT, () => {
                this._routeWindow(win);
                return GLib.SOURCE_REMOVE;
            });
        });
    }

    _ensureBgWorkspace() {
        const wm = global.workspace_manager;
        // the user's chosen place ("work on workspace N") — honor it exactly
        if (this._bgWsTarget != null && this._bgWsTarget >= 0) {
            while (wm.get_n_workspaces() <= this._bgWsTarget) {
                try {
                    wm.append_new_workspace(false, global.get_current_time());
                } catch (e) {
                    break;
                }
            }
            return Math.min(this._bgWsTarget, wm.get_n_workspaces() - 1);
        }
        if (this._bgWsIndex != null && this._bgWsIndex < wm.get_n_workspaces())
            return this._bgWsIndex;
        try {
            const ws = wm.append_new_workspace(false, global.get_current_time());
            this._bgWsIndex = wm.get_workspace_index(ws);
        } catch (e) {
            this._bgWsIndex = wm.get_n_workspaces() - 1;
        }
        return this._bgWsIndex;
    }

    _pidAncestorMatch(pid) {
        let p = pid;
        for (let i = 0; i < 12 && p > 1; i++) {
            if (this._bgPids.has(p))
                return true;
            try {
                const [, contents] = GLib.file_get_contents(`/proc/${p}/stat`);
                const txt = new TextDecoder().decode(contents);
                const after = txt.slice(txt.lastIndexOf(')') + 2).split(' ');
                p = parseInt(after[1], 10) || 0;   // field 3 = state, 4 = ppid
            } catch (e) {
                return false;
            }
        }
        return false;
    }

    _routeWindow(win) {
        if (this._bgMode === false)
            return;
        const now = GLib.get_monotonic_time();
        if (now > (this._bgUntil || 0))
            return;
        const pid = win.get_pid ? win.get_pid() : 0;
        const label = `${win.get_wm_class() ?? ''} ${win.get_title() ?? ''}`.toLowerCase();
        let hit = pid && this._bgPids.has(pid);
        if (!hit && pid)
            hit = this._pidAncestorMatch(pid);
        if (!hit)
            hit = [...this._bgApps].some(a => a && label.includes(a));
        if (!hit)
            return;
        try {
            win.change_workspace_by_index(this._ensureBgWorkspace(), false);
        } catch (e) {}
    }

    // ---- daemon client
    daemonCall(method, variant, callback, timeoutMs = 600000) {
        Gio.DBus.session.call(
            'org.kiki.Assistant', '/org/kiki/Assistant',
            'org.kiki.Assistant', method, variant, null,
            Gio.DBusCallFlags.NONE, timeoutMs, null, (conn, res) => {
                let reply = null;
                try {
                    const result = conn.call_finish(res);
                    if (result && result.n_children())
                        reply = result.get_child_value(0).unpack();
                } catch (e) {
                    reply = null;
                }
                callback(reply);
            });
    }

    openHub() {
        // "My Day with Kiki" — the phone's hub dashboard, as a GTK window
        GLib.spawn_command_line_async(
            `python3 ${GLib.get_home_dir()}/.local/share/kiki/kikid.py --hub`);
    }

    openConnect() {
        // AI Connections — the phone's 1-tap API key setup
        GLib.spawn_command_line_async(
            `python3 ${GLib.get_home_dir()}/.local/share/kiki/kikid.py --connect`);
    }

    _startDaemon() {
        // Prefer the systemd user unit; fall back to a direct spawn.
        try {
            const [, , , status] = GLib.spawn_sync(
                null, ['systemctl', '--user', 'start', 'kiki.service'],
                null, GLib.SpawnFlags.SEARCH_PATH, null);
            if (status === 0)
                return;
        } catch (e) {
        }
        GLib.spawn_command_line_async(
            `python3 ${GLib.get_home_dir()}/.local/share/kiki/kikid.py`);
    }

    setState(state) {
        this._state = state;
        this._indicator?.setState(state);
        this._bubbleFace?.setState(
            state === 'working' ? 'thinking' : state);
    }

    _onPush(role, text) {
        // the daemon delivers every message TWICE (shell call + signal) —
        // swallow the second copy; also skip the user echo shown locally
        const now = GLib.get_monotonic_time();
        if (this._lastPush && this._lastPush.role === role && this._lastPush.text === text
            && now - this._lastPush.t < 1200000) {
            this._lastPush.t = now;
            return;
        }
        this._lastPush = {role, text, t: now};
        if (role === 'theme') {
            this._indicator._applyTheme(text);
            return;
        }
        if (role === 'bgws') {
            // background-place routing: N = workspace index, -1 = auto, -2 = off
            const n = parseInt(text, 10);
            this._bgWsTarget = (isNaN(n) || n < 0) ? null : n;
            this._bgWsIndex = null;
            return;
        }
        if (role === 'user' && this._localEcho && this._localEcho.text === text
            && now - this._localEcho.t < 3000000)
            return;
        this._indicator._addBubble(role, text);
        if (role === 'step' && !this._indicator.menu.isOpen) {
            // background mode: keep the user posted, throttled
            if (!this._lastStepNotify || now - this._lastStepNotify > 25 * 1000 * 1000) {
                this._lastStepNotify = now;
                Main.notify('Kiki ⚙️', text.length > 180 ? `${text.slice(0, 180)}…` : text);
            }
        } else if (role === 'kiki' && !this._indicator.menu.isOpen) {
            this._lastStepNotify = 0;
            Main.notify('Kiki', text.length > 180 ? `${text.slice(0, 180)}…` : text);
        }
    }

    // ---- org.kiki.Shell implementation
    _makeShellImpl() {
        const ext = this;
        return {
            Ping() {
                return new GLib.Variant('(s)', ['kiki-shell']);
            },

            Notify(title, body) {
                Main.notify(title, body);
                return null;
            },

            SetState(state) {
                ext.setState(state);
                return null;
            },

            PushMessage(role, text) {
                ext._onPush(role, text);
                return null;
            },

            GetWindows() {
                return new GLib.Variant('(s)', [windowsJson()]);
            },

            GetForeground() {
                const focused = global.display.focus_window;
                if (!focused)
                    return new GLib.Variant('(s)', ['null']);
                const rect = focused.get_frame_rect();
                return new GLib.Variant('(s)', [JSON.stringify({
                    id: String(focused.get_id()),
                    app: focused.get_wm_class() ?? '?',
                    title: focused.get_title() ?? '',
                    x: rect.x, y: rect.y, w: rect.width, h: rect.height,
                    focused: true, minimized: false,
                })]);
            },

            RoutePid(pid) {
                ext._ensureBgWatch();
                ext._bgPids.add(parseInt(pid, 10) || 0);
                ext._bgUntil = GLib.get_monotonic_time() + 45 * 1000 * 1000;
                return null;
            },

            RouteApp(app) {
                ext._ensureBgWatch();
                ext._bgApps.add(String(app).toLowerCase().trim());
                ext._bgUntil = GLib.get_monotonic_time() + 45 * 1000 * 1000;
                return null;
            },

            BackgroundMode(on) {
                ext._bgMode = String(on) !== 'false' && on !== '0';
                return null;
            },

            FocusWindow(id) {
                const win = windowById(id);
                if (win) {
                    Main.activateWindow(win);
                    return new GLib.Variant('(b)', [true]);
                }
                return new GLib.Variant('(b)', [false]);
            },

            CloseWindow(id) {
                const win = windowById(id);
                if (win) {
                    win.delete(global.get_current_time());
                    return new GLib.Variant('(b)', [true]);
                }
                return new GLib.Variant('(b)', [false]);
            },

            MinimizeWindow(id) {
                const win = windowById(id);
                if (win) {
                    win.minimize();
                    return new GLib.Variant('(b)', [true]);
                }
                return new GLib.Variant('(b)', [false]);
            },

            MaximizeWindow(id) {
                const win = windowById(id);
                if (!win)
                    return new GLib.Variant('(b)', [false]);
                try {
                    win.maximize(Meta.MaximizeFlags.BOTH);
                } catch (e) {
                    try {
                        win.maximize(3);
                    } catch (e2) {
                        return new GLib.Variant('(b)', [false]);
                    }
                }
                return new GLib.Variant('(b)', [true]);
            },

            ListApps() {
                return new GLib.Variant('(s)', [appsJson()]);
            },

            OpenApp(id) {
                const app = findApp(id);
                if (app) {
                    app.activate();
                    return new GLib.Variant('(b)', [true]);
                }
                return new GLib.Variant('(b)', [false]);
            },

            async Confirm(id, message) {
                const ok = await KikiDialog.confirm(message);
                return new GLib.Variant('(b)', [ok]);
            },

            async Ask(id, question, optionsJson) {
                let options = ['yes', 'no'];
                try {
                    options = JSON.parse(optionsJson);
                } catch (e) {
                }
                const choice = await KikiDialog.ask(question, options);
                return new GLib.Variant('(s)', [choice]);
            },

            OpenChat() {
                ext._indicator.menu.open();
                return null;
            },
        };
    }
}
