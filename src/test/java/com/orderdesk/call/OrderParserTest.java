package com.orderdesk.call;

import com.orderdesk.menu.Menu;
import com.orderdesk.menu.SampleMenu;
import com.orderdesk.order.Cart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrderParserTest {
    static final Menu MENU = SampleMenu.inMemory();
    static final Lexicon LEX = new Lexicon(MENU);
    final OrderParser parser = new OrderParser(LEX);
    List<Cart.Line> cart;
    Integer last;
    Integer askedLine;
    String askedGroup;

    @BeforeEach
    void reset() {
        cart = new ArrayList<>();
        last = null;
    }

    OrderParser.Parse say(String text) {
        OrderParser.Parse p = parser.parse(text, new OrderParser.Context(cart, last, askedLine, askedGroup));
        CartEdit.Result r = CartEdit.apply(LEX, cart, p.acts(), last);
        last = r.lastLine() < 0 ? null : r.lastLine();
        return p;
    }

    List<String> cart() {
        return cart.stream().map(l -> l.qty() + "× " + LEX.item(l.itemId()).name()
                + (l.modifierIds().isEmpty() ? "" : " (" + String.join(", ", l.modifierIds().stream().map(m -> LEX.modifier(m).name()).toList()) + ")")
                + (l.note().isEmpty() ? "" : " [" + l.note() + "]")).toList();
    }

    @Test
    void aSimpleOrder() {
        OrderParser.Parse p = say("Hi, can I get two chicken tikkas, hot, and a garlic naan please");
        assertThat(p.understood()).isTrue();
        assertThat(cart()).containsExactly("2× Chicken tikka (Hot)", "1× Garlic naan");
    }

    @Test
    void oneHotAndOneMildSplitsTheLine() {
        say("two chicken tikka one hot and one mild");
        assertThat(cart()).containsExactly("1× Chicken tikka (Hot)", "1× Chicken tikka (Mild)");
    }

    @Test
    void choicesAfterWithAttachToTheItem() {
        say("a ctm with lamb, extra hot, with pilau rice");
        assertThat(cart()).containsExactly("1× Tikka masala (Lamb, Extra hot, Pilau rice)");
    }

    @Test
    void longerNamesWin() {
        say("one chicken tikka masala with chicken medium");
        assertThat(cart()).containsExactly("1× Tikka masala (Chicken, Medium)");
    }

    @Test
    void anAnswerToAChoiceQuestionGoesToTheLineAsked() {
        say("a tikka masala and a garlic naan");
        askedLine = 0;
        askedGroup = "grp-protein";
        OrderParser.Parse p = say("paneer please, medium spicy");
        assertThat(p.understood()).isTrue();
        assertThat(cart()).containsExactly("1× Tikka masala (Paneer, Medium)", "1× Garlic naan");
    }

    @Test
    void sideItemsAreItemsAfterAnd() {
        say("butter chicken mild and pilau rice and a mango lassi");
        assertThat(cart()).containsExactly("1× Butter chicken (Mild)", "1× Pilau rice", "1× Mango lassi");
    }

    @Test
    void removeAndChangeQuantity() {
        say("two garlic naans and a mango lassi");
        OrderParser.Parse p = say("actually drop the lassi");
        assertThat(p.understood()).isTrue();
        assertThat(cart()).containsExactly("2× Garlic naan");
        say("make that three garlic naan");
        assertThat(cart()).containsExactly("3× Garlic naan");
        say("make it four");
        assertThat(cart()).containsExactly("4× Garlic naan");
    }

    @Test
    void anotherOneStacks() {
        say("a mango lassi");
        say("and another mango lassi");
        assertThat(cart()).containsExactly("2× Mango lassi");
    }

    @Test
    void kitchenNotes() {
        say("a lamb rogan josh medium no onions");
        assertThat(cart()).containsExactly("1× Lamb rogan josh (Medium) [no onions]");
    }

    @Test
    void numbersAsDigitsAndWords() {
        say("3 samosas and twelve plain naan");
        assertThat(cart()).containsExactly("3× Vegetable samosa", "12× Plain naan");
    }

    @Test
    void slipsOfSpeechRecognitionStillMatch() {
        say("one garlik naan and a mango lassie");
        assertThat(cart()).containsExactly("1× Garlic naan", "1× Mango lassi");
    }

    @Test
    void forIsNotFourUnlessBeforeFood() {
        say("a dal tadka mild for Sam");
        assertThat(cart()).containsExactly("1× Dal tadka (Mild)");
    }

    @Test
    void thingsNotOnTheMenuAreReported() {
        OrderParser.Parse p = say("I'll have the lamb chops and a garlic naan");
        assertThat(cart()).containsExactly("1× Garlic naan");
        assertThat(p.understood()).isFalse();
        assertThat(p.unknown()).contains("lamb chops");
    }

    @Test
    void wholeUtteranceIntents() {
        assertThat(say("can I speak to a real person").intent()).isEqualTo(OrderParser.Intent.PERSON);
        assertThat(say("is my order ready yet").intent()).isEqualTo(OrderParser.Intent.STATUS);
        assertThat(say("no that's everything thanks").intent()).isEqualTo(OrderParser.Intent.DONE);
        OrderParser.Parse both = say("and a mango lassi, that's all");
        assertThat(both.done()).isTrue();
        assertThat(cart()).containsExactly("1× Mango lassi");
    }

    @Test
    void questionsAboutTheMenu() {
        OrderParser.Parse p = say("how much is the butter chicken");
        assertThat(p.intent()).isEqualTo(OrderParser.Intent.QUESTION);
        assertThat(p.question().itemIds()).containsExactly("itm-butter-chicken");
        assertThat(p.question().topic()).isEqualTo("price");
        assertThat(say("does the korma have nuts").question().topic()).isEqualTo("allergens");
        assertThat(say("do you have samosas").question().topic()).isEqualTo("have");
        assertThat(cart()).isEmpty();
    }

    @Test
    void noRiceRemovesTheRiceChoice() {
        say("chicken tikka hot with pilau rice");
        say("actually no rice");
        assertThat(cart()).containsExactly("1× Chicken tikka (Hot)");
    }

    @Test
    void aMisheardGreetingIsIgnored() {
        OrderParser.Parse p = say("High can I get two garlic naan and a mango lassi please.");
        assertThat(p.unknown()).isEmpty();
        assertThat(p.understood()).isTrue();
        assertThat(cart()).containsExactly("2× Garlic naan", "1× Mango lassi");
    }
}
