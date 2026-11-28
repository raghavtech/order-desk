package com.orderdesk.call;

import com.orderdesk.menu.SampleMenu;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GlossTest {
    private final Lexicon menu = new Lexicon(SampleMenu.inMemory());

    @Test
    void romanizesTeluguAndTamil() {
        assertThat(Indic.romanize("రెండు చికెన్ బిర్యానీ")).isEqualTo("rendu chiken biryani");
        assertThat(Indic.romanize("కారం")).isEqualTo("karam");
        assertThat(Indic.romanize("சமோசா")).isEqualTo("samosa");
        assertThat(Indic.romanize("கார்த்திக்")).isEqualTo("karthik");
        assertThat(Indic.romanize("பச்சை")).isEqualTo("pachai");
        assertThat(Indic.romanize("two naan")).isEqualTo("two naan");
        assertThat(Indic.language("ఒక naan")).isEqualTo("te");
        assertThat(Indic.language("ஒரு naan")).isEqualTo("ta");
        assertThat(Indic.language("one naan")).isNull();
    }

    @Test
    void soundsLikeAcrossSpellings() {
        assertThat(Indic.soundsLike("piriyani", "biryani")).isTrue();
        assertThat(Indic.soundsLike("karlik", "garlic")).isTrue();
        assertThat(Indic.soundsLike("pattar", "butter")).isTrue();
        assertThat(Indic.soundsLike("sikkan", "chicken")).isTrue();
        assertThat(Indic.soundsLike("rendu", "raita")).isFalse();
    }

    @Test
    void readsTeluguAsParserEnglish() {
        Gloss te = Gloss.of("te");
        assertThat(te.english("నాకు రెండు చికెన్ బిర్యానీ కావాలి", menu)).isEqualTo("i 2 chicken biryani want");
        assertThat(te.english("అవును, అంతే", menu)).isEqualTo("yes, thats all");
        assertThat(te.english("గార్లిక్ నాన్ తీసేయండి", menu)).isEqualTo("remove garlic naan");
        assertThat(te.english("నాన్ వద్దు", menu)).isEqualTo("remove naan");
        assertThat(te.english("వద్దు", menu)).isEqualTo("no");
        assertThat(te.english("సాయంత్రం ఏడున్నర కి", menu)).isEqualTo("7 30 pm");
        assertThat(te.english("మనిషితో మాట్లాడాలి", menu)).isEqualTo("can i speak to a person");
        assertThat(te.english("ఆర్డర్ 104 రెడీ అయ్యిందా", menu)).isEqualTo("is order 104 ready");
        assertThat(te.english("naaku rendu samosa kavali", menu)).isEqualTo("i 2 samosa want");
    }

    @Test
    void readsTamilAsParserEnglish() {
        Gloss ta = Gloss.of("ta");
        assertThat(ta.english("மூணு சமோசா, ஒரு மேங்கோ லஸ்ஸி", menu)).isEqualTo("3 samosa, 1 mango lassi");
        assertThat(ta.english("நான் ரெண்டு சமோசா வேணும்", menu)).isEqualTo("i 2 samosa want");
        assertThat(ta.english("கார்லிக் நான் வேண்டாம்", menu)).isEqualTo("remove garlic naan");
        assertThat(ta.english("கார்லிக் நான் விலை எவ்வளவு", menu)).isEqualTo("how much is garlic naan");
    }

    @Test
    void namesAreNotTurnedIntoDishes() {
        assertThat(Gloss.of("ta").english("என் பெயர் கார்த்திக்", menu, false)).isEqualTo("my name is karthik");
    }

    @Test
    void pricesAreSpokenInWords() {
        assertThat(Phrases.of("te").money("$16.99")).isEqualTo("16 డాలర్లు 99 సెంట్లు");
        assertThat(Phrases.of("ta").money("₹540.00")).isEqualTo("540 ரூபாய்");
        assertThat(Phrases.of("en").money("$16.99")).isEqualTo("$16.99");
    }

    @Test
    void splitsTeluguRepliesIntoSentences() {
        assertThat(VoiceClient.parts("సరే, garlic naan తీసేశాను. మీ ఆర్డర్ నంబర్ 104, 6:20 PM కి రెడీ అవుతుంది.")).hasSize(2);
    }
}
