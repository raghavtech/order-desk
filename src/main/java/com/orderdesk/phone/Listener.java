package com.orderdesk.phone;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds the caller's utterances in the phone audio: speech starts after a few loud frames, and ends after a pause.
 * The threshold follows the line's background noise. While the assistant is speaking, the caller has to be clearly
 * louder and for longer to count, so a cough or line noise doesn't cut the assistant off.
 */
final class Listener {
    /** Twilio sends 20 ms frames. */
    static final int FRAME_MS = 20;
    static final int END_SILENCE_MS = 550;
    static final int MIN_SPEECH_MS = 300;
    static final int MAX_SPEECH_MS = 20_000;
    static final int PREROLL_MS = 300;
    static final int BARGE_IN_MS = 240;

    interface Events {
        /** The caller started talking over the assistant. */
        void bargeIn();

        /** A whole utterance, as 8 kHz PCM. */
        void utterance(short[] pcm);
    }

    private final Events events;
    private final List<short[]> preroll = new ArrayList<>();
    private final List<short[]> speech = new ArrayList<>();
    private double floor = 0.004;
    private int loud;
    private int quiet;
    private boolean bargedIn;

    Listener(Events events) {
        this.events = events;
    }

    void frame(short[] pcm, boolean assistantSpeaking) {
        double rms = Audio.rms(pcm);
        double threshold = Math.max(0.02, floor * 3) * (assistantSpeaking ? 2 : 1);
        if (speech.isEmpty()) {
            // Background noise is learned from quiet frames only, or a long sentence would raise its own bar.
            if (rms < threshold) {
                floor = Math.max(0.002, floor * 0.98 + rms * 0.02);
            }
            preroll.add(pcm);
            if (preroll.size() * FRAME_MS > PREROLL_MS) {
                preroll.remove(0);
            }
            loud = rms > threshold ? loud + 1 : 0;
            int needed = assistantSpeaking ? BARGE_IN_MS / FRAME_MS : 3;
            if (loud >= needed) {
                speech.addAll(preroll);
                preroll.clear();
                quiet = 0;
                bargedIn = false;
                if (assistantSpeaking) {
                    bargedIn = true;
                    events.bargeIn();
                }
            }
            return;
        }
        speech.add(pcm);
        quiet = rms < threshold / (bargedIn ? 2 : 1) ? quiet + 1 : 0;
        int ms = speech.size() * FRAME_MS;
        if (quiet * FRAME_MS >= END_SILENCE_MS || ms >= MAX_SPEECH_MS) {
            List<short[]> frames = new ArrayList<>(speech);
            speech.clear();
            loud = 0;
            if (ms - quiet * FRAME_MS >= MIN_SPEECH_MS) {
                int total = frames.stream().mapToInt(f -> f.length).sum();
                short[] all = new short[total];
                int o = 0;
                for (short[] f : frames) {
                    System.arraycopy(f, 0, all, o, f.length);
                    o += f.length;
                }
                events.utterance(all);
            }
        }
    }

    boolean hearing() {
        return !speech.isEmpty();
    }
}
