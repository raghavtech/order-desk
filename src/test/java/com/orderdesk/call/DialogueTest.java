package com.orderdesk.call;

import com.orderdesk.eval.TestShop;
import com.orderdesk.menu.SampleMenu;
import com.orderdesk.order.Order;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Whole phone conversations, with the parser only (no language model). */
class DialogueTest {
    TestShop shop;
    Dialogue d;
    Conversation c;

    @BeforeEach
    void start() {
        shop = new TestShop(SampleMenu.inMemory(), null);
        d = new Dialogue(shop, new Phrases());
        c = new Conversation();
        c.callerPhone = "+15552013344";
        assertThat(d.greet(c)).startsWith("Thanks for calling Spice Route.").contains("recorded");
    }

    String say(String s) {
        Dialogue.Reply r = d.handle(c, s);
        return r.text();
    }

    @Test
    void aWholeOrder() {
        assertThat(say("hi can I get two chicken tikka one hot one mild and a garlic naan"))
                .isEqualTo("1 chicken tikka, hot, 1 chicken tikka, mild and 1 garlic naan. Anything else?");
        assertThat(say("and a tikka masala")).isEqualTo("Which protein would you like for the tikka masala? Chicken, lamb, goat, paneer, prawn or mixed vegetable.");
        assertThat(say("lamb")).isEqualTo("Which spice level would you like for the tikka masala? Mild, medium, hot or extra hot.");
        assertThat(say("medium please")).isEqualTo("1 tikka masala, lamb, medium. Anything else?");
        assertThat(say("no that's all")).isEqualTo("What name should I put the order under?");
        assertThat(say("it's Sam")).isEqualTo("Is the number you're calling from, ending in 3344, the best one to reach you?");
        assertThat(say("yes")).isEqualTo("Does anyone have a food allergy we should know about?");
        assertThat(say("I'm allergic to nuts")).isEqualTo("Would you like it as soon as possible, or for a later time?");
        String readBack = say("as soon as possible");
        assertThat(readBack).startsWith("So that's 1 chicken tikka, hot, 1 chicken tikka, mild, 1 garlic naan and 1 tikka masala, lamb, medium.")
                .contains("I've noted the allergy: I'm allergic to nuts.")
                .contains("Please note, the tikka masala contains tree nuts.")
                .contains("Your total is $49.46, ready at 6:20 PM. Shall I place the order?");
        assertThat(say("yes please")).isEqualTo("Your order number is 101, and it'll be ready at 6:20 PM. Anything else?");
        assertThat(say("no thanks")).isEqualTo("Thanks for calling Spice Route. Goodbye!");
        assertThat(c.stage).isEqualTo(Conversation.Stage.ENDED);
        Order o = shop.placed.get(0);
        assertThat(o.customerName()).isEqualTo("Sam");
        assertThat(o.phone()).isEqualTo("+15552013344");
        assertThat(o.lines()).hasSize(4);
        assertThat(o.totalCents()).isEqualTo(1399 * 2 + 449 + 1499 + 200);
    }

    @Test
    void changesAtTheReadBack() {
        say("two garlic naan and a mango lassi, that's it");
        say("Priya");
        say("yes");
        say("no");
        assertThat(say("at 7:30")).contains("for pickup at 7:30 PM");
        assertThat(say("actually drop the lassi")).contains("I've taken off the mango lassi").contains("So that's 2 garlic naan.");
        assertThat(say("make it 8 o'clock")).contains("for pickup at 8:00 PM");
        assertThat(say("yes")).startsWith("Your order number is 101");
        assertThat(shop.placed.get(0).requestedAt()).isNotNull();
    }

    @Test
    void notUnderstoodTwiceHandsOff() {
        assertThat(say("the blue one from last week")).startsWith("Sorry, I didn't catch that.");
        Dialogue.Reply r = d.handle(c, "you know, the usual thing");
        assertThat(r.effect()).isEqualTo(Dialogue.Effect.HANDOFF);
        assertThat(c.handoffReason).contains("twice");
    }

    @Test
    void askingForAPersonHandsOff() {
        Dialogue.Reply r = d.handle(c, "can I talk to a person please");
        assertThat(r.effect()).isEqualTo(Dialogue.Effect.HANDOFF);
        assertThat(r.text()).isEqualTo("Let me get someone for you. Please hold on.");
    }

    @Test
    void menuQuestionsAreAnsweredFromTheMenu() {
        assertThat(say("how much is the butter chicken")).isEqualTo("The butter chicken is $15.49. What would you like to order?");
        assertThat(say("does the korma have nuts")).isEqualTo("The korma contains milk / dairy and tree nuts. What would you like to order?");
        assertThat(say("do you have lamb chops")).startsWith("Sorry, we don't have lamb chops.");
    }

    @Test
    void soldOutItemsComeOffWithAnApology() {
        TestShop s = new TestShop(soldOutNaan(), null);
        d = new Dialogue(s, new Phrases());
        assertThat(say("a mango lassi and a garlic naan"))
                .isEqualTo("Sorry, the garlic naan is sold out today. 1 mango lassi. Anything else?");
    }

    @Test
    void statusOfAnEarlierOrder() {
        say("a mango lassi, that's all");
        say("Sam");
        say("yes");
        say("no");
        say("asap");
        say("yes");
        say("no");
        c = new Conversation();
        c.callerPhone = "+15552013344";
        assertThat(say("hi is my order ready yet")).isEqualTo("Order 101 is in the queue, and should be ready at 6:05 PM. Anything else?");
    }

    @Test
    void aCallerWithoutCallerIdGivesANumber() {
        c.callerPhone = null;
        say("a samosa, that's all");
        say("Lee");
        assertThat(c.stage).isEqualTo(Conversation.Stage.PHONE_NUMBER);
        assertThat(say("five five five two oh one three three four four")).isEqualTo("Does anyone have a food allergy we should know about?");
        assertThat(c.phone).isEqualTo("5552013344");
    }

    static com.orderdesk.menu.Menu soldOutNaan() {
        var m = SampleMenu.inMemory();
        var items = m.items().stream().map(i -> i.name().equals("Garlic naan")
                ? new com.orderdesk.menu.Menu.Item(i.id(), i.categoryId(), i.name(), i.description(), i.priceCents(), i.prepMinutes(),
                i.stationId(), i.allergens(), i.tags(), i.aliases(), false, i.availableFrom(), i.availableUntil(), i.sort(), i.groupIds())
                : i).toList();
        return new com.orderdesk.menu.Menu(m.stations(), m.categories(), items, m.groups());
    }

    @Test
    void statusOfASpecificOrderNumber() {
        for (String item : new String[] {"a mango lassi", "a kulfi", "a samosa"}) {
            c = new Conversation();
            c.callerPhone = "+15552013344";
            say(item + ", that's all");
            say("Sam");
            say("yes");
            say("no");
            say("asap");
            say("yes");
        }
        c = new Conversation();
        c.callerPhone = "+15552013344";
        assertThat(say("is my order ready?")).startsWith("Order 101 is in the queue").contains("Order 102").contains("Order 103");
        assertThat(say("is my previous order like 102 ready?")).isEqualTo("Order 102 is in the queue, and should be ready at 6:05 PM. Anything else?");
        assertThat(say("I'm asking about 101")).startsWith("Order 101 is in the queue");
        assertThat(say("what about order one oh three")).startsWith("Order 103 is in the queue");
        assertThat(say("and 109?")).startsWith("Sorry, I can't find an order 109 today.");
    }

    @Test
    void wantingToOrderIsNotADish() {
        assertThat(say("Can I place a new order?")).isEqualTo("Of course. What would you like to order?");
        assertThat(say("I'd like to order for pickup")).isEqualTo("Of course. What would you like to order?");
        assertThat(c.misses).isZero();
        assertThat(say("two garlic naan")).isEqualTo("2 garlic naan. Anything else?");
    }

    @Test
    void theModelCantCallASentenceADish() {
        assertThat(OrderAgent.dishLike("Can I place a new order?")).isFalse();
        assertThat(OrderAgent.dishLike("status of my order")).isFalse();
        assertThat(OrderAgent.dishLike("lamb chops")).isTrue();
        assertThat(OrderAgent.dishLike("fish and chips")).isTrue();
    }
}
