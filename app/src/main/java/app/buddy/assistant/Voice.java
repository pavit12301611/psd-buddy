package app.buddy.assistant;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;

/** Speech in (Android's recognizer) and speech out (text-to-speech) for chats. Main thread only. */
final class Voice {
    interface Listener {
        void onPartial(String text);

        void onFinal(String text);

        /** Stopped without a result (silence, error, cancelled). message may be null. */
        void onEnd(String message);

        /** Microphone loudness, 0..1, many times a second while recording. */
        default void onLevel(float level) {
        }

        /** What's happening when not simply recording ("Starting Claude…", "Transcribing…"); null: recording. */
        default void onStatus(String status) {
        }
    }

    /**
     * Notices that the user stopped talking, from the microphone's loudness (Claude's and ChatGPT's dictation have no
     * end-of-speech of their own; Android's recognizer does). Follows the room's noise so a car or a street works.
     */
    static final class EndOfSpeech {
        private static final long PAUSE_MS = 1800, NOTHING_SAID_MS = 8000;
        private final long start = System.currentTimeMillis();
        private float floor = -1;
        private boolean spoke;
        private long quietSince;

        /** A level (0..1); true once the user has spoken and then paused. */
        boolean feed(float v) {
            long now = System.currentTimeMillis();
            // the noise floor: follows quiet levels at once, louder ones only slowly
            floor = floor < 0 || v < floor ? v : floor + (v - floor) * 0.003f;
            if (v > floor + 0.18f) {
                spoke = true;
                quietSince = 0;
            } else if (v < floor + 0.10f) {
                if (quietSince == 0) quietSince = now;
            }
            if (spoke) return quietSince != 0 && now - quietSince > PAUSE_MS;
            return now - start > NOTHING_SAID_MS;
        }
    }

    private static SpeechRecognizer recognizer;
    private static Listener current;
    private static TextToSpeech tts;
    private static boolean ttsReady;
    private static String pending;

    private Voice() {
    }

    static boolean micAllowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Asks for the microphone, saying first which answer to give: one given "Only this time" ends when Buddy has been
     * out of sight for a minute, which Android does by stopping Buddy, a task that is running included (issue #54).
     */
    static void askMic(android.app.Activity a, int code) {
        android.widget.Toast.makeText(a, R.string.voice_mic_while_using, android.widget.Toast.LENGTH_LONG).show();
        a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, code);
    }

    static boolean listening() {
        return current != null || ClaudeDictation.active() || CodexDictation.active();
    }

    /** Languages offered for voice: {BCP-47 tag, name}. */
    static final String[][] LANGUAGES = {
            {"en-US", "English"}, {"en-IN", "English · India"}, {"hi-IN", "हिन्दी / Hinglish"},
            {"fr-FR", "Français"}, {"de-DE", "Deutsch"}, {"ar-TN", "العربية · تونس"},
            {"ar-SA", "العربية"}, {"es-ES", "Español"}, {"it-IT", "Italiano"}, {"pt-PT", "Português"},
            {"nl-NL", "Nederlands"}, {"tr-TR", "Türkçe"}, {"ru-RU", "Русский"}, {"ja-JP", "日本語"},
    };

    static String languageName(String tag) {
        for (String[] l : LANGUAGES) if (l[0].equals(tag)) return l[1];
        return tag;
    }

    /** Warm up the chosen engine (a chat or the bubble opened) so the first tap on the mic is quick. */
    static void prepare(Context c) {
        String engine = Prefs.voiceEngine(c), lang = Prefs.voiceLang(c);
        if ("claude".equals(engine) && ClaudeDictation.supports(lang)) ClaudeDictation.prepare(c, lang);
        else if ("chatgpt".equals(engine)) CodexDictation.prepare(c);
    }

    /** Start listening. Returns an error message, or null when started. */
    static String listen(Context c, Listener given) {
        if (!micAllowed(c)) return c.getString(R.string.voice_mic_needed);
        if (CodexLive.on()) return c.getString(R.string.live_mic_busy); // the call has the microphone
        stopListening();
        stopSpeaking();
        final Listener l = endpoint(c, given);
        SpeechPause.listen(c); // before the microphone starts, so it hears the user and not the video (#56)
        String lang = Prefs.voiceLang(c);
        // Claude's dictation (on the user's Claude plan) for the languages it supports; otherwise the phone's
        if ("claude".equals(Prefs.voiceEngine(c)) && ClaudeDictation.supports(lang)) {
            return unwatchOnError(l, ClaudeDictation.listen(c, lang, l));
        }
        if ("chatgpt".equals(Prefs.voiceEngine(c))) return unwatchOnError(l, CodexDictation.listen(c, l));
        if (!SpeechRecognizer.isRecognitionAvailable(c)) return unwatchOnError(l, c.getString(R.string.voice_no_recognizer));
        current = l;
        l.onStatus(c.getString(R.string.voice_starting));
        recognizer = SpeechRecognizer.createSpeechRecognizer(c.getApplicationContext());
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onPartialResults(Bundle b) {
                String t = best(b);
                if (t != null && current == l) l.onPartial(t);
            }

            @Override
            public void onResults(Bundle b) {
                String t = best(b);
                finish();
                if (t != null && !t.trim().isEmpty()) l.onFinal(t.trim());
                else l.onEnd(c.getString(R.string.voice_didnt_catch));
            }

            @Override
            public void onError(int error) {
                finish();
                l.onEnd(error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        ? c.getString(R.string.voice_didnt_catch) : error == SpeechRecognizer.ERROR_CLIENT ? null
                        : c.getString(R.string.voice_error, error));
            }

            @Override
            public void onReadyForSpeech(Bundle b) {
                if (current == l) l.onStatus(null);
            }

            @Override
            public void onRmsChanged(float rms) { // about -2 (quiet) to 10 dB (loud)
                if (current == l) l.onLevel(Math.max(0f, Math.min(1f, (rms + 2f) / 12f)));
            }

            @Override public void onBeginningOfSpeech() {}
            @Override public void onBufferReceived(byte[] buf) {}
            @Override
            public void onEndOfSpeech() {
                if (current == l) l.onStatus(c.getString(R.string.voice_finishing));
            }
            @Override public void onEvent(int type, Bundle b) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang);
        ArrayList<String> langs = new ArrayList<>(java.util.Arrays.asList(Prefs.voiceLangs(c).split(",")));
        if (langs.size() > 1 && android.os.Build.VERSION.SDK_INT >= 33) {
            // detect which of the user's languages is being spoken
            i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, langs);
        }
        if (langs.size() > 1 && android.os.Build.VERSION.SDK_INT >= 34) {
            // and follow a switch of language mid-sentence
            i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, langs);
        }
        recognizer.startListening(i);
        return null;
    }

    /** The listening that endpoint() watches now: an earlier one's timer must not end a later one. */
    private static Listener watched;
    private static final android.os.Handler ends = new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * Buddy's own end of listening (issue #60), on top of the engine's: done once the words heard so far haven't
     * changed for the chosen pause after the user started speaking, or at the longest recording. Noise around (music,
     * a car) keeps the engine listening, as it waits for quiet; it doesn't make new words, so this pause still ends.
     */
    private static Listener endpoint(Context c, final Listener l) {
        final long pause = Prefs.voicePauseMs(c), max = Prefs.voiceMaxMs(c);
        if (pause <= 0 && max <= 0) return l; // Auto: the engine decides, as before
        final long started = android.os.SystemClock.elapsedRealtime();
        final Listener[] me = new Listener[1];
        final String[] last = {""};
        final long[] changed = {0};
        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (watched != me[0]) return;
                long now = android.os.SystemClock.elapsedRealtime();
                boolean pauseDone = pause > 0 && !last[0].trim().isEmpty() && now - changed[0] >= pause;
                if ((max > 0 && now - started >= max) || pauseDone) {
                    watched = null;
                    finishListening(); // what was heard goes out, as a tap would send it
                    return;
                }
                ends.postDelayed(this, 200);
            }
        };
        me[0] = new Listener() {
            @Override
            public void onPartial(String text) {
                String t = text == null ? "" : text;
                if (!t.equals(last[0])) {
                    last[0] = t;
                    changed[0] = android.os.SystemClock.elapsedRealtime();
                }
                l.onPartial(text);
            }

            @Override
            public void onFinal(String text) {
                if (watched == me[0]) watched = null;
                l.onFinal(text);
            }

            @Override
            public void onEnd(String message) {
                if (watched == me[0]) watched = null;
                l.onEnd(message);
            }

            @Override
            public void onLevel(float level) {
                l.onLevel(level);
            }

            @Override
            public void onStatus(String status) {
                l.onStatus(status);
            }
        };
        watched = me[0];
        ends.postDelayed(tick, 200);
        return me[0];
    }

    /** Listening didn't start (error): endpoint()'s timer has nothing to end. */
    private static String unwatchOnError(Listener l, String error) {
        if (error != null && watched == l) watched = null;
        return error;
    }

    /** Stop listening now; whatever was heard so far is delivered as the final result. */
    static void finishListening() {
        if (ClaudeDictation.active()) {
            ClaudeDictation.finish();
            return;
        }
        if (CodexDictation.active()) {
            CodexDictation.finish();
            return;
        }
        if (recognizer != null) recognizer.stopListening();
    }

    static void stopListening() {
        if (ClaudeDictation.active()) {
            ClaudeDictation.cancel();
            return;
        }
        if (CodexDictation.active()) {
            CodexDictation.cancel();
            return;
        }
        Listener l = current;
        if (recognizer != null) recognizer.cancel();
        finish();
        if (l != null) l.onEnd(null);
    }

    private static void finish() {
        current = null;
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
    }

    private static String best(Bundle b) {
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? null : r.get(0);
    }

    // ------------------------------------------------------------- speaking

    static void speak(Context c, String text) {
        // the words spoken in place of code and links are plain text, not regex replacement syntax
        String code = " " + java.util.regex.Matcher.quoteReplacement(c.getString(R.string.voice_code_omitted)) + " ";
        String link = java.util.regex.Matcher.quoteReplacement(c.getString(R.string.voice_link));
        // emojis and pictographs are never spoken (they'd be read out word-for-word): strip them for every engine
        String clean = text.replaceAll("```[\\s\\S]*?```", code)
                .replaceAll("[*_`#>|]", "")
                .replaceAll("\\[(.*?)\\]\\(.*?\\)", "$1")
                .replaceAll("https?://\\S+", link)
                .replaceAll("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{FE00}-\\x{FE0F}\\x{200D}\\x{20E3}]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (clean.isEmpty()) return;
        SpeechPause.begin(c);
        watchSpeech(c.getApplicationContext());
        String engine = Prefs.speechEngine(c);
        if ("elevenlabs".equals(engine) && ElevenLabs.signedIn(c)) {
            final Context app = c.getApplicationContext();
            ElevenLabs.speak(app, clean, t -> { // Kiki's neural girl voice if ElevenLabs' fails
                SpeechPause.begin(app);
                KikiGirlVoice.speak(app, t, t2 -> {
                    SpeechPause.begin(app);
                    phoneSpeak(app, t2);
                });
            });
            return;
        }
        if ("chatgpt".equals(engine) && SetupState.planSignedIn(c, "codex")) {
            final Context app = c.getApplicationContext();
            CodexSpeech.speak(app, clean, t -> { // Kiki's neural girl voice if ChatGPT's fails
                SpeechPause.begin(app);
                KikiGirlVoice.speak(app, t, t2 -> {
                    SpeechPause.begin(app);
                    phoneSpeak(app, t2);
                });
            });
            return;
        }
        if ("kiki".equals(engine)) {
            final Context app = c.getApplicationContext();
            KikiGirlVoice.speak(app, clean, t -> {
                SpeechPause.begin(app);
                phoneSpeak(app, t);
            });
            return;
        }
        phoneSpeak(c, clean);
    }

    // ------------------------------------------------------------- live speech (streaming replies)

    /** Text arriving piece by piece while a reply is being written; complete sentences speak as they arrive. */
    private static final StringBuilder liveBuf = new StringBuilder();

    /**
     * Speak a reply as it streams in: the words that arrive are buffered, and each complete sentence is spoken at
     * once (live voice) instead of waiting for the whole reply. Main thread only.
     */
    static void speakLive(Context c, String text) {
        if (text == null || text.isEmpty()) return;
        liveBuf.append(text);
        String buf = liveBuf.toString();
        // speak up to the last complete sentence (. ! ? । or newline); the rest waits for the next chunk
        int last = -1;
        for (int i = 0; i < buf.length(); i++) {
            char ch = buf.charAt(i);
            if (ch == '.' || ch == '!' || ch == '?' || ch == '।' || ch == '\n') last = i;
        }
        if (last < 0) return; // no sentence complete yet: keep waiting
        String sentence = buf.substring(0, last + 1).trim();
        liveBuf.delete(0, last + 1);
        if (!sentence.isEmpty()) speak(c, sentence);
    }

    /** The streamed reply ended: speak whatever sentence is left (its tail had no end punctuation yet). */
    static void finishLive(Context c) {
        String rest = liveBuf.toString().trim();
        liveBuf.setLength(0);
        if (!rest.isEmpty()) speak(c, rest);
    }

    /** A new run starts (or speech is stopped): nothing left from a streamed reply is spoken. */
    static void clearLive() {
        liveBuf.setLength(0);
    }

    private static final android.os.Handler speechHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private static boolean watchingSpeech;
    private static boolean sawActiveSpeech;
    private static long speechWatchStartedAt;

    private static void watchSpeech(final Context app) {
        speechWatchStartedAt = System.currentTimeMillis();
        sawActiveSpeech = false;
        if (watchingSpeech) return;
        watchingSpeech = true;
        speechHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!watchingSpeech) return;
                boolean active = isSpeaking();
                BuddyService svc = BuddyService.get();
                if (svc != null && svc.bubble() != null) svc.bubble().refreshSpeechFace();
                if (active) {
                    sawActiveSpeech = true;
                    speechHandler.postDelayed(this, 260);
                    return;
                }
                // Allow up to 2.4s for async language detection / network TTS to start speaking
                if (!sawActiveSpeech && System.currentTimeMillis() - speechWatchStartedAt < 2400) {
                    speechHandler.postDelayed(this, 260);
                    return;
                }
                watchingSpeech = false;
                if (svc != null && svc.bubble() != null) svc.bubble().refreshSpeechFace();
                if (sawActiveSpeech && Prefs.handsFreeTalk(app) && !listening()) {
                    speechHandler.postDelayed(() -> {
                        if (!Prefs.handsFreeTalk(app) || isSpeaking() || listening()) return;
                        ChatActivity chat = ChatActivity.activeHandsFreeTarget();
                        if (chat != null) {
                            chat.resumeHandsFreeMic();
                        } else if (svc != null && svc.bubble() != null) {
                            svc.bubble().resumeHandsFreeMic();
                        }
                    }, 420);
                }
            }
        }, 200);
    }

    static boolean isStopVoicePhrase(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9 ]", "").trim();
        return t.equals("stop listening") || t.equals("stop talking") || t.equals("go quiet")
                || t.equals("bye kiki") || t.equals("stop hands free") || t.equals("hands free off")
                || t.equals("bas kiki") || t.equals("ruk ja kiki") || t.equals("chup ho ja");
    }

    private static void phoneSpeak(Context c, String clean) {
        appCtx = c.getApplicationContext();
        if (tts == null) {
            pending = clean;
            tts = new TextToSpeech(c.getApplicationContext(), status -> {
                ttsReady = status == TextToSpeech.SUCCESS;
                if (ttsReady) {
                    tts.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                    applyGirlProsody(appCtx);
                    if (pending != null) say(pending);
                }
                pending = null;
            });
        } else if (ttsReady) {
            applyGirlProsody(appCtx);
            say(clean);
        } else {
            pending = clean;
        }
    }

    private static void applyGirlProsody(Context c) {
        if (tts == null || !ttsReady) return;
        String persona = c == null ? "kawaii" : Prefs.kikiGirlVoice(c);
        tts.setSpeechRate("kawaii".equals(persona) ? 1.05f : 1.03f);
        tts.setPitch("kawaii".equals(persona) ? 1.18f : 1.10f);
    }

    private static int femaleVoiceScore(android.speech.tts.Voice v) {
        String name = v.getName() == null ? "" : v.getName().toLowerCase(java.util.Locale.ROOT);
        String feats = v.getFeatures() == null ? "" : v.getFeatures().toString().toLowerCase(java.util.Locale.ROOT);
        // Penalize known male voice markers across Google Speech Services & Samsung TTS
        if (feats.contains("gender=male") || name.contains("_male") || name.contains("-male")
                || name.contains("-ene-") || name.contains("-enb-") || name.contains("-hib-")
                || name.contains("-hic-") || name.contains("-iom-") || name.contains("-tpd-")
                || name.contains("-gbb-") || name.contains("-gbd-") || name.contains("smt_m")) {
            return -2000;
        }
        int score = v.getQuality();
        if (!v.isNetworkConnectionRequired()) score += 20;
        if (feats.contains("gender=female") || feats.contains("female")
                || name.contains("female") || name.contains("-end-") || name.contains("-ena-")
                || name.contains("-enc-") || name.contains("-hia-") || name.contains("-hid-")
                || name.contains("-hie-") || name.contains("-sfg-") || name.contains("-iob-")
                || name.contains("-tpf-") || name.contains("-tpc-") || name.contains("-gba-")
                || name.contains("-gbg-") || name.contains("smt_f") || name.contains("f00")) {
            score += 2000;
        }
        return score;
    }

    /** The user's region for a language ("BR" for pt), or "": from the TTS engine's own voice, then the phone's languages. */
    private static String region(String language) {
        try {
            android.speech.tts.Voice def = tts.getDefaultVoice();
            if (def != null && language.equals(def.getLocale().getLanguage()) && !def.getLocale().getCountry().isEmpty())
                return def.getLocale().getCountry();
        } catch (Exception ignored) { // (some engines throw before a voice is loaded)
        }
        android.os.LocaleList phone = android.os.LocaleList.getDefault();
        for (int i = 0; i < phone.size(); i++) {
            java.util.Locale l = phone.get(i);
            if (language.equals(l.getLanguage()) && !l.getCountry().isEmpty()) return l.getCountry();
        }
        return "";
    }

    /** Speak in the reply's own language: detect it (on a worker thread), then pick a matching female voice. */
    private static void say(String text) {
        final Context c = appCtx;
        new Thread(() -> {
            java.util.Locale loc = KikiGirlVoice.hasDevanagari(text) ? new java.util.Locale("hi", "IN")
                    : (c == null ? null : detectLanguage(c, text));
            if (loc == null) {
                String persona = c == null ? "kawaii" : Prefs.kikiGirlVoice(c);
                loc = "hinglish".equals(persona) ? new java.util.Locale("en", "IN") : java.util.Locale.getDefault();
            }
            final java.util.Locale targetLoc = loc;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (tts == null || !ttsReady) return;
                applyGirlProsody(c);
                if (targetLoc != null && tts.isLanguageAvailable(targetLoc) >= TextToSpeech.LANG_AVAILABLE) {
                    String region = region(targetLoc.getLanguage());
                    if (region.isEmpty() && !targetLoc.getCountry().isEmpty()) region = targetLoc.getCountry();
                    tts.setLanguage(region.isEmpty() ? targetLoc : new java.util.Locale(targetLoc.getLanguage(), region));
                    try {
                        android.speech.tts.Voice best = null;
                        int bestScore = Integer.MIN_VALUE;
                        for (android.speech.tts.Voice v : tts.getVoices()) {
                            if (v.getLocale() == null || !v.getLocale().getLanguage().equals(targetLoc.getLanguage())) continue;
                            if (v.getFeatures() != null && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                            int sc = femaleVoiceScore(v);
                            if (!region.isEmpty() && region.equalsIgnoreCase(v.getLocale().getCountry())) sc += 250;
                            if (sc > bestScore) {
                                bestScore = sc;
                                best = v;
                            }
                        }
                        if (best != null) tts.setVoice(best);
                    } catch (Exception ignored) {
                    }
                }
                String cleanOffline = text.replaceAll("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]", " ").trim();
                if (!cleanOffline.isEmpty()) {
                    tts.speak(cleanOffline, TextToSpeech.QUEUE_ADD, new Bundle(), "buddy-" + System.nanoTime());
                }
            });
        }, "tts-language").start();
    }

    private static Context appCtx;

    private static java.util.Locale detectLanguage(Context c, String text) {
        try {
            android.view.textclassifier.TextClassificationManager m =
                    c.getSystemService(android.view.textclassifier.TextClassificationManager.class);
            android.view.textclassifier.TextLanguage r = m.getTextClassifier().detectLanguage(
                    new android.view.textclassifier.TextLanguage.Request.Builder(text).build());
            if (r.getLocaleHypothesisCount() > 0 && r.getConfidenceScore(r.getLocale(0)) > 0.5f) {
                return r.getLocale(0).toLocale();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Kiki is reading something aloud (Kiki Girl Voice, phone voice, ElevenLabs, or ChatGPT's). */
    static boolean isSpeaking() {
        return KikiGirlVoice.active() || CodexSpeech.active() || ElevenLabs.active()
                || (tts != null && ttsReady && tts.isSpeaking());
    }

    static void stopSpeaking() {
        watchingSpeech = false;
        clearLive(); // a stopped reply's remaining sentences aren't spoken
        KikiGirlVoice.stop();
        CodexSpeech.stop();
        ElevenLabs.stop();
        if (tts != null && ttsReady) tts.stop();
        BuddyService svc = BuddyService.get();
        if (svc != null && svc.bubble() != null) svc.bubble().refreshSpeechFace();
    }
}
