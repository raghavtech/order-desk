package com.orderdesk.call;

import com.orderdesk.config.AppSettings;
import com.orderdesk.config.OpeningHours;
import com.orderdesk.eval.TestShop;
import com.orderdesk.menu.SampleMenu;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The owner's choices on a call: name, tone, their own words, today's announcement and specials, and opening hours. */
class AssistantPersonaTest {
    TestShop shop;
    Conversation c;

    /** The test shop's clock: Friday 27 November 2026, 6 pm. */
    static final String TODAY = "2026-11-27";

    @BeforeEach
    void start() {
        shop = new TestShop(SampleMenu.inMemory(), null);
        c = new Conversation();
        c.callerPhone = "+15552013344";
    }

    String greet() {
        return new Dialogue(shop, new Phrases()).greet(c);
    }

    @Test
    void theDefaultGreetingIsUnchanged() {
        assertThat(greet()).isEqualTo("Thanks for calling Spice Route. This is the automated assistant, and this call is recorded. "
                + "You can ask for a person at any time. What can I get for you?");
    }

    @Test
    void nameAndTone() {
        shop.assistant.name = "Priya";
        assertThat(greet()).contains("This is Priya, the automated assistant");
        shop.assistant.tone = AppSettings.Tone.WARM;
        assertThat(greet()).startsWith("Hi, thanks for calling Spice Route!").contains("I'm Priya, the shop's automated assistant")
                .endsWith("What can I get you today?");
        shop.assistant.tone = AppSettings.Tone.BRIEF;
        assertThat(greet()).isEqualTo("Spice Route, hello. This call is recorded. Ask for a person any time. What would you like?");
    }

    @Test
    void theOwnersOwnWordsPerLanguage() {
        shop.assistant.greeting.put("en", "Namaste, welcome to {shop}!");
        shop.assistant.goodbye.put("en", "Thank you, see you soon at {shop}.");
        assertThat(greet()).startsWith("Namaste, welcome to Spice Route! This is the automated assistant, and this call is recorded.");
        assertThat(new Dialogue(shop, new Phrases()).goodbyeIn("en")).isEqualTo("Thank you, see you soon at Spice Route.");
        // English words are never read to a Telugu caller: the built-in Telugu greeting stays.
        assertThat(new Dialogue(shop, new Phrases()).welcomeIn("te")).startsWith("నేను ఆటోమేటెడ్ అసిస్టెంట్‌ని");
        shop.assistant.goodbye.put("te", "{shop} కి థాంక్స్!");
        assertThat(new Dialogue(shop, new Phrases()).goodbyeIn("te")).isEqualTo("Spice Route కి థాంక్స్!");
    }

    @Test
    void announcementAndSpecialsInTheGreeting() {
        shop.today = new Today(Map.of("en", "We're out of lamb today", "te", "ఈరోజు లాంబ్ అయిపోయింది."), TODAY,
                List.of("itm-lamb-rogan-josh", "itm-mango-lassi"), TODAY);
        assertThat(greet()).isEqualTo("Thanks for calling Spice Route. This is the automated assistant, and this call is recorded. "
                + "You can ask for a person at any time. We're out of lamb today. Today's specials are the lamb rogan josh and the mango lassi. "
                + "What can I get for you?");
        assertThat(new Dialogue(shop, new Phrases()).welcomeIn("te")).contains("ఈరోజు లాంబ్ అయిపోయింది.").contains("ఈరోజు స్పెషల్: lamb rogan josh మరియు mango lassi.");
        shop.assistant.specialsInGreeting = false;
        assertThat(greet()).doesNotContain("specials");
    }

    @Test
    void yesterdaysAnnouncementAndSpecialsAreNotRead() {
        shop.today = new Today(Map.of("en", "Half-price naan"), "2026-11-26", List.of("itm-mango-lassi"), "2026-11-26");
        assertThat(greet()).doesNotContain("Half-price").doesNotContain("special");
    }

    @Test
    void recommendationsLeadWithTodaysSpecials() {
        shop.today = new Today(Map.of(), null, List.of("itm-lamb-rogan-josh"), TODAY);
        Dialogue d = new Dialogue(shop, new Phrases());
        d.greet(c);
        assertThat(d.handle(c, "any specials today?").text()).startsWith("Today's special is the lamb rogan josh").contains("Would you like to try it?");
    }

    @Test
    void openingHours() {
        shop.hours.enabled = true;
        Dialogue d = new Dialogue(shop, new Phrases());
        d.greet(c);
        assertThat(d.handle(c, "what time do you close?").text()).startsWith("We're open today from 11:00 AM to 10:00 PM.");
        // A pickup time after closing is refused, and the caller asked again.
        d.handle(c, "a mango lassi");
        d.handle(c, "that's all");
        d.handle(c, "Sam");
        d.handle(c, "yes");
        d.handle(c, "no");
        assertThat(d.handle(c, "at 11 pm").text()).isEqualTo("Sorry, we close at 10:00 PM. What time would you like to pick it up?");
        assertThat(d.handle(c, "at 9 pm").text()).contains("Shall I place the order?");
    }

    @Test
    void closedCallsHearWhenWeOpenAndEnd() {
        shop.hours.enabled = true;
        shop.hours.week.get(4).open = "19:00"; // Friday opens at 7 pm; it's 6 pm.
        c.languages = List.of("en", "te", "ta");
        c.stage = Conversation.Stage.LANGUAGE;
        assertThat(greet()).isEqualTo("Thanks for calling Spice Route. Sorry, we're closed right now. We open today at 7:00 PM. "
                + "క్షమించండి, ఇప్పుడు షాప్ మూసి ఉంది. మేము ఈరోజు 7:00 PM కి తెరుస్తాం. "
                + "மன்னிக்கவும், இப்போது கடை மூடியிருக்கிறது. நாங்கள் இன்று 7:00 PM-க்கு திறப்போம்.");
        assertThat(c.stage).isEqualTo(Conversation.Stage.ENDED);
        shop.assistant.closed.put("en", "We're shut. Back {opens}!");
        c.stage = Conversation.Stage.LANGUAGE;
        c.languages = List.of("en");
        assertThat(greet()).isEqualTo("Thanks for calling Spice Route. We're shut. Back today at 7:00 PM!");
    }

    @Test
    void hoursPastMidnightBelongToTheDayTheyStart() {
        AppSettings.Hours h = new AppSettings.Hours();
        h.enabled = true;
        h.week.forEach(d -> {
            d.open = "17:00";
            d.close = "01:00";
        });
        OpeningHours oh = new OpeningHours(h, TestShop.ZONE);
        ZonedDateTime satHalfPastMidnight = ZonedDateTime.of(2026, 11, 28, 0, 30, 0, 0, TestShop.ZONE);
        ZonedDateTime satTwo = satHalfPastMidnight.plusHours(2);
        assertThat(oh.openAt(satHalfPastMidnight.toInstant().toEpochMilli())).isTrue();
        assertThat(oh.openAt(satTwo.toInstant().toEpochMilli())).isFalse();
        assertThat(oh.nextOpening(satTwo.toInstant().toEpochMilli()).getHour()).isEqualTo(17);
    }
}
