package com.orderdesk.phone;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AudioTest {
    @Test
    void muLawRoundTripsWithinItsPrecision() {
        for (int v = -32000; v <= 32000; v += 97) {
            short back = Audio.decode(new byte[] {Audio.encode((short) v)})[0];
            // μ-law keeps about 13 bits: the error grows with loudness.
            assertThat(Math.abs(back - v)).isLessThanOrEqualTo(Math.max(16, Math.abs(v) / 16));
        }
        assertThat(Audio.decode(new byte[] {Audio.encode((short) 0)})[0]).isZero();
    }

    @Test
    void wavFilesRoundTripAndResampleTo8k() {
        short[] tone = new short[24000];
        for (int i = 0; i < tone.length; i++) {
            tone[i] = (short) (8000 * Math.sin(2 * Math.PI * 440 * i / 24000.0));
        }
        Audio.Pcm p = Audio.readWav(Audio.wav(tone, 24000, 1));
        assertThat(p.rate()).isEqualTo(24000);
        assertThat(p.samples()).hasSize(24000);
        short[] down = Audio.to8k(p.samples(), p.rate());
        assertThat(down).hasSize(8000);
        assertThat(Audio.rms(down)).isBetween(0.15, 0.2);
        assertThat(Audio.wavToMulaw8k(Audio.wav(tone, 24000, 1))).hasSize(8000);
    }

    @Test
    void signaturesMatchTwilioExample() {
        // The example from Twilio's security documentation.
        String url = "https://mycompany.com/myapp.php?foo=1&bar=2";
        var params = java.util.Map.of("CallSid", "CA1234567890ABCDE", "Caller", "+12349013030", "Digits", "1234",
                "From", "+12349013030", "To", "+18005551212");
        assertThat(TwilioSignature.sign("12345", url, params)).isEqualTo("0/KCTR6DLpKmkAf8muzZqo1nDgQ=");
        assertThat(TwilioSignature.valid("12345", url, params, "0/KCTR6DLpKmkAf8muzZqo1nDgQ=")).isTrue();
        assertThat(TwilioSignature.valid("12345", url, params, "nope")).isFalse();
    }

    @Test
    void theListenerFindsUtterancesAndBargeIns() {
        java.util.List<Integer> utterances = new java.util.ArrayList<>();
        int[] bargeIns = {0};
        Listener l = new Listener(new Listener.Events() {
            @Override public void bargeIn() { bargeIns[0]++; }
            @Override public void utterance(short[] pcm) { utterances.add(pcm.length); }
        });
        short[] quiet = new short[160];
        short[] loud = new short[160];
        for (int i = 0; i < 160; i++) {
            loud[i] = (short) (6000 * Math.sin(i / 3.0));
        }
        for (int i = 0; i < 50; i++) l.frame(quiet, false);
        for (int i = 0; i < 50; i++) l.frame(loud, false);   // one second of speech
        for (int i = 0; i < 50; i++) l.frame(quiet, false);  // a pause ends it
        assertThat(utterances).hasSize(1);
        assertThat(utterances.get(0)).isGreaterThan(8000);
        for (int i = 0; i < 5; i++) l.frame(loud, true);     // 100 ms over the assistant: not enough
        for (int i = 0; i < 50; i++) l.frame(quiet, true);
        assertThat(bargeIns[0]).isZero();
        for (int i = 0; i < 30; i++) l.frame(loud, true);    // 600 ms: the caller is talking over it
        assertThat(bargeIns[0]).isEqualTo(1);
    }
}
