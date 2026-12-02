package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * OpenCode Web Studio: runs `opencode web --port 4096 --hostname 0.0.0.0` inside Kiki's Linux with the phone MCP tools
 * attached, so the user can open OpenCode's full browser workspace on this phone or from a computer on Wi-Fi/Tailscale.
 */
final class OpenCodeRemote {
    enum State { OFF, STARTING, ACTIVE, ERROR }

    interface Listener {
        void onOpenCodeRemoteChanged();
    }

    static final int PORT = 4096;
    static volatile State state = State.OFF;
    static volatile String detail = "", url = null;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Listener> listeners = new ArrayList<>();
    private static Process proc;
    private static boolean starting;
    private static long lastStart;
    private static int quickFails;

    private OpenCodeRemote() {
    }

    static void addListener(Listener l) {
        listeners.add(l);
    }

    static void removeListener(Listener l) {
        listeners.remove(l);
    }

    private static void set(State s, String d) {
        state = s;
        detail = d == null ? "" : d;
        main.post(() -> {
            for (Listener l : new ArrayList<>(listeners)) l.onOpenCodeRemoteChanged();
        });
    }

    static void ensure(Context c) {
        final Context app = c.getApplicationContext();
        synchronized (OpenCodeRemote.class) {
            if (!Prefs.opencodeRemote(app) || proc != null || starting) return;
            if (!SetupState.signedIn(app, "opencode")) {
                set(State.ERROR, app.getString(R.string.setup_set_up_first, "OpenCode"));
                return;
            }
            starting = true;
        }
        set(State.STARTING, "");
        new Thread(() -> run(app)).start();
    }

    static void stop() {
        Process p;
        synchronized (OpenCodeRemote.class) {
            p = proc;
            proc = null;
            starting = false;
        }
        if (p != null) p.destroy();
        url = null;
        quickFails = 0;
        set(State.OFF, "");
    }

    static String lanUrl(Context c) {
        InetAddress tail = Tailnet.address(c);
        if (tail != null) return "http://" + tail.getHostAddress() + ":" + PORT;
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        return "http://" + a.getHostAddress() + ":" + PORT;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "http://127.0.0.1:" + PORT;
    }

    private static void run(Context app) {
        String last = "";
        try {
            Helper.sync(app);
            Process p = Linux.builder(app, "/bin/bash", "/root/bin/opencode-remote", Prefs.token(app)).start();
            synchronized (OpenCodeRemote.class) {
                starting = false;
                if (!Prefs.opencodeRemote(app)) {
                    p.destroy();
                    return;
                }
                proc = p;
            }
            lastStart = System.currentTimeMillis();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    String clean = line.replaceAll("\u001B\\[[0-9;?]*[ -/]*[@-~]", "").trim();
                    if (clean.isEmpty()) continue;
                    last = clean;
                    if (clean.contains("ELU_OC_WEB_READY") || clean.contains("4096") || clean.toLowerCase().contains("listening")) {
                        url = "http://127.0.0.1:" + PORT;
                        quickFails = 0;
                        if (state != State.ACTIVE) set(State.ACTIVE, lanUrl(app));
                    }
                }
            }
            p.waitFor();
        } catch (Exception e) {
            if (Prefs.opencodeRemote(app)) set(State.ERROR, app.getString(R.string.remote_start_failed, e.getMessage()));
        }
        boolean wanted;
        synchronized (OpenCodeRemote.class) {
            starting = false;
            wanted = proc != null && Prefs.opencodeRemote(app);
            proc = null;
        }
        url = null;
        if (!wanted) return;
        if (System.currentTimeMillis() - lastStart < 30_000) quickFails++;
        if (quickFails >= 3) {
            set(State.ERROR, last.isEmpty() ? app.getString(R.string.remote_keeps_stopping) : last);
            return;
        }
        set(State.STARTING, "");
        main.postDelayed(() -> ensure(app), 3000L * (quickFails + 1));
    }
}
