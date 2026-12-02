package app.buddy.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Full Turbo for OpenCode: keeps a warm `opencode serve` instance ready on 127.0.0.1:4097 inside its own
 * persistent proot so phone-assistant chats attach in ~80ms instead of cold-starting Node/Bun + MCP on every message.
 */
final class OpenCodeDaemon {
    static final int PORT = 4097;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Process proc;
    private static boolean starting;
    private static long lastStart;
    private static int quickFails;

    private OpenCodeDaemon() {
    }

    static synchronized boolean running() {
        return proc != null || starting;
    }

    static void ensure(Context c) {
        final Context app = c.getApplicationContext();
        synchronized (OpenCodeDaemon.class) {
            if (!Prefs.warmDaemon(app) || !Linux.installed(app) || proc != null || starting) return;
            if (!SetupState.signedIn(app, "opencode")) return;
            starting = true;
        }
        new Thread(() -> run(app)).start();
    }

    static void restart(Context c) {
        stop();
        if (Prefs.warmDaemon(c)) main.postDelayed(() -> ensure(c), 400);
    }

    static void stop() {
        Process p;
        synchronized (OpenCodeDaemon.class) {
            p = proc;
            proc = null;
            starting = false;
        }
        if (p != null) p.destroy();
        quickFails = 0;
    }

    private static void run(Context app) {
        try {
            Helper.sync(app);
            Helper.writePermissions(app);
            Process p = Linux.builder(app, "/bin/bash", "/root/bin/opencode-warm", McpServer.warmToken()).start();
            synchronized (OpenCodeDaemon.class) {
                starting = false;
                if (!Prefs.warmDaemon(app)) {
                    p.destroy();
                    return;
                }
                proc = p;
            }
            lastStart = System.currentTimeMillis();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.contains("listening") || line.contains("4097")) quickFails = 0;
                }
            }
            p.waitFor();
        } catch (Exception ignored) {
        }
        boolean wanted;
        synchronized (OpenCodeDaemon.class) {
            starting = false;
            wanted = proc != null && Prefs.warmDaemon(app);
            proc = null;
        }
        if (!wanted) return;
        if (System.currentTimeMillis() - lastStart < 30_000) quickFails++;
        if (quickFails >= 3) return;
        main.postDelayed(() -> ensure(app), 4000L * (quickFails + 1));
    }
}
