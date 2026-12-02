package app.buddy.assistant;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Kiki's built-in sweet neural girl voice engine — works out of the box with zero API keys.
 *
 * Layer 1: Microsoft Edge Read-Aloud Neural Voices (Ana Kawaii, Neerja Hinglish, Swara Hindi, Ava, Maisie)
 *          streamed over TLS WebSocket with sentence pipelining for low latency.
 * Layer 2: Automatic fallback to cloud female TTS MP3 with sweet feminine pitch/speed shaping.
 * Layer 3: Seamless offline fallback to Voice.phoneSpeak's strictly-female Android voice selector.
 */
final class KikiGirlVoice {
    static final String[][] PERSONAS = {
            {"kawaii", "🎀 Cute Kawaii"},
            {"hinglish", "🌸 Desi Bestie"},
            {"ava", "✨ Warm Bestie"},
            {"maisie", "💫 Sweet Pixie"},
    };

    private static final String EDGE_HOST = "speech.platform.bing.com";
    private static final String EDGE_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final String EDGE_GEC_VERSION = "1-130.0.2849.68";
    private static final long WIN_EPOCH = 11644473600L;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();
    private static final ExecutorService prefetchPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kiki-voice-prefetch");
        t.setDaemon(true);
        return t;
    });
    private static final SecureRandom rng = new SecureRandom();

    private static volatile Thread worker;
    private static volatile MediaPlayer player;
    private static volatile boolean busy;
    private static volatile int generation;

    private KikiGirlVoice() {
    }

    static boolean active() {
        return busy || player != null || !queue.isEmpty();
    }

    static String personaLabel(String id) {
        for (String[] p : PERSONAS) if (p[0].equals(id)) return p[1];
        return PERSONAS[0][1];
    }

    static String sampleLine(String id) {
        if ("hinglish".equals(id)) {
            return "Haanji bestie! Main Kiki hoon, tumhari personal assistant aur best friend. Batao aaj kya plan hai?";
        }
        if ("ava".equals(id)) {
            return "Hey bestie! I'm Kiki, right here with you. Tell me what you want to build or plan today!";
        }
        if ("maisie".equals(id)) {
            return "Hi there! I'm Kiki! Just tell me any feature or task you need and I'll take care of it!";
        }
        return "Hiya bestie! Main Kiki hoon! Aaj ka din super productive aur cute banate hain, bolo kya karna hai?";
    }

    static synchronized void speak(Context c, String text, CodexSpeech.Fallback offlineFallback) {
        final Context app = c.getApplicationContext();
        List<String> chunks = splitIntoChunks(text);
        if (chunks.isEmpty()) return;
        queue.addAll(chunks);
        if (worker != null) return;
        worker = new Thread(() -> {
            Future<SynthResult> nextFuture = null;
            String prefetchedText = null;
            int prefetchedGen = -1;
            while (true) {
                String chunk = queue.poll();
                if (chunk == null) {
                    synchronized (KikiGirlVoice.class) {
                        if (queue.isEmpty()) {
                            busy = false;
                            worker = null;
                            return;
                        }
                    }
                    continue;
                }
                int gen = generation;
                busy = true;
                try {
                    String persona = Prefs.kikiGirlVoice(app);
                    SynthResult current;
                    if (nextFuture != null && chunk.equals(prefetchedText) && gen == prefetchedGen) {
                        current = nextFuture.get(12, TimeUnit.SECONDS);
                    } else {
                        current = synthesizeChunk(chunk, persona);
                    }
                    nextFuture = null;
                    prefetchedText = null;
                    if (gen != generation) continue;

                    // Pipeline the next sentence while this sentence plays so speech flows naturally
                    final String upcoming = queue.peek();
                    if (upcoming != null && gen == generation) {
                        prefetchedText = upcoming;
                        prefetchedGen = gen;
                        final String pCopy = persona;
                        nextFuture = prefetchPool.submit(() -> synthesizeChunk(upcoming, pCopy));
                    }

                    File mp3File = new File(app.getCacheDir(), "kiki_voice_" + (System.nanoTime() & 0xFFFF) + ".mp3");
                    try (FileOutputStream fos = new FileOutputStream(mp3File)) {
                        fos.write(current.mp3);
                    }
                    try {
                        playMp3(mp3File, gen, current.usedFallback ? persona : null);
                    } finally {
                        //noinspection ResultOfMethodCallIgnored
                        mp3File.delete();
                    }
                } catch (Exception e) {
                    if (gen != generation) continue;
                    // Offline or network blocked: hand remaining text smoothly to strictly-female phone TTS
                    StringBuilder rest = new StringBuilder(chunk);
                    String rem;
                    while ((rem = queue.poll()) != null) {
                        rest.append(' ').append(rem);
                    }
                    final String fallbackText = rest.toString();
                    main.post(() -> {
                        if (offlineFallback != null) offlineFallback.say(fallbackText);
                    });
                } finally {
                    if (queue.isEmpty()) busy = false;
                }
            }
        }, "kiki-girl-voice");
        worker.start();
    }

    static void stop() {
        queue.clear();
        generation++;
        busy = false;
        main.post(() -> {
            MediaPlayer p = player;
            player = null;
            if (p != null) {
                try {
                    p.stop();
                } catch (Exception ignored) {
                }
                try {
                    p.release();
                } catch (Exception ignored) {
                }
            }
        });
    }

    private static final class SynthResult {
        final byte[] mp3;
        final boolean usedFallback;

        SynthResult(byte[] mp3, boolean usedFallback) {
            this.mp3 = mp3;
            this.usedFallback = usedFallback;
        }
    }

    private static SynthResult synthesizeChunk(String chunk, String persona) throws Exception {
        try {
            byte[] edge = edgeSynthesize(chunk, persona);
            if (edge != null && edge.length > 256) {
                return new SynthResult(edge, false);
            }
        } catch (Exception ignored) {
        }
        byte[] g = googleTtsSynthesize(chunk, persona);
        if (g != null && g.length > 128) {
            return new SynthResult(g, true);
        }
        throw new Exception("Cloud neural girl voice unavailable");
    }

    // --------------------------------------------------------- Layer 1: Edge Neural Girl Voices

    private static byte[] edgeSynthesize(String text, String persona) throws Exception {
        boolean hindiScript = hasDevanagari(text);
        String voiceName;
        String langTag;
        String pitch;
        String rate;
        if (hindiScript) {
            voiceName = "hi-IN-SwaraNeural";
            langTag = "hi-IN";
            pitch = "kawaii".equals(persona) ? "+10Hz" : "+5Hz";
            rate = "+5%";
        } else if ("hinglish".equals(persona)) {
            voiceName = "en-IN-NeerjaExpressiveNeural";
            langTag = "en-IN";
            pitch = "+5Hz";
            rate = "+4%";
        } else if ("ava".equals(persona)) {
            voiceName = "en-US-AvaMultilingualNeural";
            langTag = "en-US";
            pitch = "+3Hz";
            rate = "+3%";
        } else if ("maisie".equals(persona)) {
            voiceName = "en-GB-MaisieNeural";
            langTag = "en-GB";
            pitch = "+4Hz";
            rate = "+4%";
        } else {
            // Default "kawaii": Microsoft's ultra-cute, soft, youthful girl voice
            voiceName = "en-US-AnaNeural";
            langTag = "en-US";
            pitch = "+6Hz";
            rate = "+5%";
        }

        String connId = UUID.randomUUID().toString().replace("-", "");
        String gec = generateSecMsGec();
        String path = "/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=" + EDGE_TOKEN
                + "&Sec-MS-GEC=" + gec
                + "&Sec-MS-GEC-Version=" + EDGE_GEC_VERSION
                + "&ConnectionId=" + connId;

        byte[] wsKeyBytes = new byte[16];
        rng.nextBytes(wsKeyBytes);
        String wsKey = Base64.getEncoder().encodeToString(wsKeyBytes);
        String muid = randomHexUpper(16);

        try (SSLSocket sock = (SSLSocket) SSLSocketFactory.getDefault().createSocket(EDGE_HOST, 443)) {
            sock.setSoTimeout(8500);
            sock.startHandshake();
            OutputStream out = sock.getOutputStream();
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream(), 16384);

            String upgrade = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + EDGE_HOST + "\r\n"
                    + "Origin: chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold\r\n"
                    + "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0\r\n"
                    + "Pragma: no-cache\r\n"
                    + "Cache-Control: no-cache\r\n"
                    + "Cookie: muid=" + muid + ";\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n\r\n";
            out.write(upgrade.getBytes(StandardCharsets.UTF_8));
            out.flush();

            String statusHeaders = readHttpHeaders(in);
            if (!statusHeaders.startsWith("HTTP/1.1 101")) {
                throw new Exception("Edge WS status: " + statusHeaders.split("\r\n")[0]);
            }

            String ts = edgeTimestamp();
            String configMsg = "X-Timestamp:" + ts + "\r\n"
                    + "Content-Type:application/json; charset=utf-8\r\n"
                    + "Path:speech.config\r\n\r\n"
                    + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{"
                    + "\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                    + "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}";
            sendMaskedText(out, configMsg);

            String reqId = UUID.randomUUID().toString().replace("-", "");
            String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='" + langTag + "'>"
                    + "<voice name='" + voiceName + "'>"
                    + "<prosody pitch='" + pitch + "' rate='" + rate + "'>"
                    + escapeXml(text)
                    + "</prosody></voice></speak>";
            String ssmlMsg = "X-RequestId:" + reqId + "\r\n"
                    + "Content-Type:application/ssml+xml\r\n"
                    + "X-Timestamp:" + ts + "Z\r\n"
                    + "Path:ssml\r\n\r\n"
                    + ssml;
            sendMaskedText(out, ssmlMsg);

            ByteArrayOutputStream mp3 = new ByteArrayOutputStream(32768);
            while (true) {
                int b0 = in.read();
                int b1 = in.read();
                if (b0 < 0 || b1 < 0) break;
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    int h0 = in.read(), h1 = in.read();
                    if (h0 < 0 || h1 < 0) break;
                    len = ((h0 & 0xFF) << 8) | (h1 & 0xFF);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        int hb = in.read();
                        if (hb < 0) throw new EOFException();
                        len = (len << 8) | (hb & 0xFF);
                    }
                }
                if (len < 0 || len > 8 * 1024 * 1024) break;
                byte[] mask = null;
                if (masked) {
                    mask = new byte[4];
                    readFully(in, mask, 4);
                }
                byte[] payload = new byte[(int) len];
                readFully(in, payload, (int) len);
                if (mask != null) {
                    for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
                }
                if (opcode == 0x8) {
                    break; // Close frame
                } else if (opcode == 0x9) {
                    sendMaskedFrame(out, 0xA, payload); // Pong
                } else if (opcode == 0x2 && payload.length >= 2) {
                    int hdrLen = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
                    if (2 + hdrLen <= payload.length) {
                        String hdr = new String(payload, 2, hdrLen, StandardCharsets.UTF_8);
                        if (hdr.contains("Path:audio") && payload.length > 2 + hdrLen) {
                            mp3.write(payload, 2 + hdrLen, payload.length - 2 - hdrLen);
                        }
                    }
                } else if (opcode == 0x1) {
                    String txt = new String(payload, StandardCharsets.UTF_8);
                    if (txt.contains("Path:turn.end")) break;
                }
            }
            return mp3.toByteArray();
        }
    }

    private static String generateSecMsGec() throws Exception {
        long ticks = (System.currentTimeMillis() / 1000L) + WIN_EPOCH;
        ticks -= (ticks % 300L);
        long winTicks = ticks * 10_000_000L;
        String input = winTicks + EDGE_TOKEN;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(input.getBytes(StandardCharsets.US_ASCII));
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest) {
            hex.append(String.format(Locale.ROOT, "%02X", b & 0xFF));
        }
        return hex.toString();
    }

    private static String randomHexUpper(int bytes) {
        byte[] b = new byte[bytes];
        rng.nextBytes(b);
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (byte v : b) sb.append(String.format(Locale.ROOT, "%02X", v & 0xFF));
        return sb.toString();
    }

    private static String edgeTimestamp() {
        SimpleDateFormat sdf = new SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static String readHttpHeaders(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(512);
        int state = 0;
        while (buf.size() < 16384) {
            int b = in.read();
            if (b < 0) throw new EOFException("EOF in WS handshake");
            buf.write(b);
            if (state == 0 && b == '\r') state = 1;
            else if (state == 1 && b == '\n') state = 2;
            else if (state == 2 && b == '\r') state = 3;
            else if (state == 3 && b == '\n') break;
            else state = (b == '\r') ? 1 : 0;
        }
        return buf.toString("UTF-8");
    }

    private static void sendMaskedText(OutputStream out, String text) throws Exception {
        sendMaskedFrame(out, 0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendMaskedFrame(OutputStream out, int opcode, byte[] payload) throws Exception {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(payload.length + 14);
        frame.write(0x80 | (opcode & 0x0F));
        int len = payload.length;
        if (len <= 125) {
            frame.write(0x80 | len);
        } else if (len <= 65535) {
            frame.write(0x80 | 126);
            frame.write((len >> 8) & 0xFF);
            frame.write(len & 0xFF);
        } else {
            frame.write(0x80 | 127);
            long l = len;
            for (int i = 7; i >= 0; i--) frame.write((int) ((l >> (i * 8)) & 0xFF));
        }
        byte[] mask = new byte[4];
        rng.nextBytes(mask);
        frame.write(mask);
        for (int i = 0; i < len; i++) {
            frame.write((payload[i] ^ mask[i & 3]) & 0xFF);
        }
        out.write(frame.toByteArray());
        out.flush();
    }

    private static void readFully(InputStream in, byte[] buf, int len) throws Exception {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    // --------------------------------------------------------- Layer 2: Cloud Female TTS Fallback

    private static byte[] googleTtsSynthesize(String chunk, String persona) throws Exception {
        String trimmed = chunk.length() > 195 ? chunk.substring(0, 195) : chunk;
        String tl = hasDevanagari(trimmed) ? "hi"
                : "hinglish".equals(persona) ? "en-IN"
                : "maisie".equals(persona) ? "en-GB" : "en-US";
        String url = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl="
                + tl + "&q=" + Uri.encode(trimmed);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(7000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36");
        try {
            if (conn.getResponseCode() != 200) throw new Exception("HTTP " + conn.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    // --------------------------------------------------------- Playback & Sentence Splitting

    private static void playMp3(File f, int gen, String shapePersona) throws Exception {
        final Object done = new Object();
        final boolean[] over = {false};
        main.post(() -> {
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                mp.setDataSource(f.getAbsolutePath());
                mp.setOnCompletionListener(m -> finishPlayer(m, done, over));
                mp.setOnErrorListener((m, what, extra) -> {
                    finishPlayer(m, done, over);
                    return true;
                });
                mp.prepare();
                if (gen != generation) {
                    finishPlayer(mp, done, over);
                    return;
                }
                if (shapePersona != null) {
                    try {
                        float pitch = "kawaii".equals(shapePersona) ? 1.13f : 1.05f;
                        PlaybackParams pp = new PlaybackParams().setPitch(pitch).setSpeed(1.06f);
                        mp.setPlaybackParams(pp);
                    } catch (Exception ignored) {
                    }
                }
                player = mp;
                mp.start();
            } catch (Exception e) {
                synchronized (done) {
                    over[0] = true;
                    done.notifyAll();
                }
            }
        });
        synchronized (done) {
            while (!over[0] && gen == generation) done.wait(350);
        }
    }

    private static void finishPlayer(MediaPlayer m, Object done, boolean[] over) {
        try {
            m.release();
        } catch (Exception ignored) {
        }
        if (player == m) player = null;
        synchronized (done) {
            over[0] = true;
            done.notifyAll();
        }
    }

    static boolean hasDevanagari(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '\u0900' && ch <= '\u097F') return true;
        }
        return false;
    }

    static List<String> splitIntoChunks(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        // Strip emojis that TTS might awkwardly read word-for-word ("sparkles", "fire") while keeping natural punctuation
        String cleaned = raw.replaceAll("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]", " ")
                .replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) return out;

        String[] parts = cleaned.split("(?<=[.!?।\\n])\\s+");
        StringBuilder cur = new StringBuilder();
        for (String p : parts) {
            String piece = p.trim();
            if (piece.isEmpty()) continue;
            if (cur.length() > 0 && cur.length() + 1 + piece.length() > 185) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            }
            if (piece.length() > 185) {
                if (cur.length() > 0) {
                    out.add(cur.toString().trim());
                    cur.setLength(0);
                }
                // Split extra-long run-on clause at commas/spaces
                int idx = 0;
                while (idx < piece.length()) {
                    int end = Math.min(piece.length(), idx + 185);
                    if (end < piece.length()) {
                        int comma = piece.lastIndexOf(',', end);
                        int space = piece.lastIndexOf(' ', end);
                        if (comma > idx + 60) end = comma + 1;
                        else if (space > idx + 40) end = space;
                    }
                    String sub = piece.substring(idx, end).trim();
                    if (!sub.isEmpty()) out.add(sub);
                    idx = end;
                }
            } else {
                if (cur.length() > 0) cur.append(' ');
                cur.append(piece);
            }
        }
        if (cur.length() > 0) out.add(cur.toString().trim());
        return out;
    }
}
