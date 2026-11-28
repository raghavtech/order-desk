package com.orderdesk.phone;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Both sides of a phone call, in step: the caller on the left channel, the assistant on the right. The caller's
 * audio arrives continuously (silence included), so its length is the call's clock; the assistant's speech is laid
 * in at the moment it was sent.
 */
final class Recorder {
    private short[] caller = new short[Audio.RATE * 60];
    private short[] assistant = new short[Audio.RATE * 60];
    private int callerLen;
    private int assistantEnd;

    synchronized void caller(short[] pcm) {
        ensure(callerLen + pcm.length);
        System.arraycopy(pcm, 0, caller, callerLen, pcm.length);
        callerLen += pcm.length;
    }

    synchronized void assistant(short[] pcm) {
        int at = Math.max(assistantEnd, callerLen);
        ensure(at + pcm.length);
        System.arraycopy(pcm, 0, assistant, at, pcm.length);
        assistantEnd = at + pcm.length;
    }

    /** Stops the assistant's queued speech here, as the caller interrupted it. */
    synchronized void cut() {
        if (assistantEnd > callerLen) {
            java.util.Arrays.fill(assistant, callerLen, assistantEnd, (short) 0);
            assistantEnd = callerLen;
        }
    }

    synchronized int seconds() {
        return callerLen / Audio.RATE;
    }

    synchronized void write(Path file) {
        int n = Math.max(callerLen, assistantEnd);
        short[] stereo = new short[n * 2];
        for (int i = 0; i < n; i++) {
            stereo[2 * i] = caller[i];
            stereo[2 * i + 1] = assistant[i];
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, Audio.wav(stereo, Audio.RATE, 2));
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void ensure(int n) {
        if (n > caller.length) {
            int size = Math.max(n, caller.length * 2);
            caller = java.util.Arrays.copyOf(caller, size);
            assistant = java.util.Arrays.copyOf(assistant, size);
        }
    }
}
