package com.orderdesk.call;

import com.orderdesk.eval.TestShop;
import com.orderdesk.menu.SampleMenu;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The language menu at the start of a call, and keeping the chosen language. */
class LanguageMenuTest {
    Dialogue d;
    Conversation c;
    String greeting;

    @BeforeEach
    void start() {
        d = new Dialogue(new TestShop(SampleMenu.inMemory(), null), new Phrases());
        c = new Conversation();
        c.callerPhone = "+15552013344";
        c.languages = List.of("en", "te", "ta");
        c.stage = Conversation.Stage.LANGUAGE;
        greeting = d.greet(c);
    }

    String say(String s) {
        return d.handle(c, s).text();
    }

    @Test
    void offersEachLanguageInItsOwnWords() {
        assertThat(greeting).isEqualTo("Thanks for calling Spice Route. This call is recorded. For English, press or say 1. "
                + "తెలుగు కోసం 2 నొక్కండి, లేదా చెప్పండి. தமிழுக்கு 3 அழுத்துங்கள், அல்லது சொல்லுங்கள்.");
        List<String> parts = VoiceClient.parts(greeting);
        // Each line is spoken separately, in its own language's voice.
        assertThat(parts.stream().map(p -> VoiceClient.languageOf(p, "en")).toList()).startsWith("en").endsWith("en", "te", "ta");
    }

    @Test
    void aKeyChoosesTelugu() {
        assertThat(say("2")).startsWith("నేను ఆటోమేటెడ్ అసిస్టెంట్‌ని");
        assertThat(c.language).isEqualTo("te");
        assertThat(c.stage).isEqualTo(Conversation.Stage.ORDERING);
        assertThat(say("రెండు garlic naan")).isEqualTo("2 garlic naan. ఇంకా ఏమైనా కావాలా?");
    }

    @Test
    void theNumberSaidInTeluguOrTamilOrTheLanguageName() {
        assertThat(say("మూడు")).startsWith("நான் ஆட்டோமேட்டட்");
        assertThat(c.language).isEqualTo("ta");
        start();
        assertThat(say("ఒకటి")).startsWith("This is the automated assistant");
        assertThat(c.language).isEqualTo("en");
        start();
        assertThat(say("తెలుగు")).startsWith("నేను");
        start();
        assertThat(say("Tamil please")).startsWith("நான்");
        start();
        assertThat(say("Pelugu.")).startsWith("నేను");
    }

    @Test
    void aCallerWhoStartsOrderingGetsTheLanguageTheyOrderedIn() {
        assertThat(say("எனக்கு ரெண்டு சிக்கன் டிக்கா காரமா வேணும்")).isEqualTo("2 chicken tikka, hot. வேறு ஏதாவது வேண்டுமா?");
        assertThat(c.language).isEqualTo("ta");
    }

    @Test
    void askedAgainOnceThenTheGreetingLanguage() {
        assertThat(say("hmm")).startsWith("Sorry, I didn't get that.").contains("తెలుగు కోసం 2");
        assertThat(c.stage).isEqualTo(Conversation.Stage.LANGUAGE);
        assertThat(say("")).startsWith("This is the automated assistant");
        assertThat(c.language).isEqualTo("en");
    }

    @Test
    void theLanguageStaysForTheWholeCall() {
        say("1");
        assertThat(say("two garlic naan")).isEqualTo("2 garlic naan. Anything else?");
        // Words in another script later on don't change the call's language.
        say("రెండు mango lassi");
        assertThat(c.language).isEqualTo("en");
        assertThat(say("that's all")).isEqualTo("What name should I put the order under?");
    }
}
