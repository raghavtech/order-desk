package com.orderdesk.call;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VoiceClientTest {
    @Test
    void numbersAreSpokenTheWayPeopleSayThem() {
        assertThat(VoiceClient.speakable("Your order number is 101, and it'll be ready at 6:20 PM."))
                .isEqualTo("Your order number is 1 0 1, and it'll be ready at 6 20 P M.");
        assertThat(VoiceClient.speakable("ready at 7:00 PM, or 7:05 PM")).isEqualTo("ready at 7 P M, or 7 oh 5 P M");
        assertThat(VoiceClient.speakable("the number ending in 3344")).isEqualTo("the number ending in 3 3 4 4");
    }

    @Test
    void repliesSplitIntoSentences() {
        assertThat(VoiceClient.parts("Okay. 2 garlic naan. Anything else?")).containsExactly("Okay. 2 garlic naan. Anything else?");
        assertThat(VoiceClient.parts("So that's 1 chicken tikka, hot and 1 garlic naan. Your total is $18.48, ready at 6:20 PM. Shall I place the order?"))
                .hasSize(2);
    }
}
