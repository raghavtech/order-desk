package com.orderdesk.order;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class QuoteServiceTest {
    static final ZoneId ZONE = ZoneId.of("America/Chicago");
    static final long MIN = 60_000L;

    static long at(int h, int m) {
        return ZonedDateTime.of(2026, 11, 27, h, m, 0, 0, ZONE).toInstant().toEpochMilli();
    }

    @Test
    void anOrdersSizeIsItsLongestItemPlusPackingAndItsTotalWork() {
        var lines = List.of(
                new Cart.PricedLine("a", "Tikka", 2, 0, List.of(), 0, "", null, null, List.of(), 15),
                new Cart.PricedLine("b", "Naan", 3, 0, List.of(), 0, "", null, null, List.of(), 4));
        assertThat(QuoteService.size(lines, 3)).containsExactly(18, 42);
    }

    @Test
    void asapOnAQuietKitchenIsNowPlusLeadRoundedUpToFiveMinutes() {
        Quote q = QuoteService.quote(18, 30, null, at(18, 31), Map.of(), 36, ZONE);
        assertThat(q.promisedAt()).isEqualTo(at(18, 50));
        assertThat(q.scheduled()).isFalse();
        assertThat(q.requestedFits()).isNull();
        assertThat(q.message()).isEqualTo("Ready at 6:50 PM.");
    }

    @Test
    void asapSkipsFullSlots() {
        Map<Long, Integer> load = new HashMap<>();
        load.put(at(18, 45) / QuoteService.SLOT, 30);
        load.put(at(19, 0) / QuoteService.SLOT, 36);
        Quote q = QuoteService.quote(18, 10, null, at(18, 31), load, 36, ZONE);
        // 6:50 is in the 6:45 slot (30 + 10 > 36), 7:00 is full, so 7:15.
        assertThat(q.promisedAt()).isEqualTo(at(19, 15));
        assertThat(q.message()).isEqualTo("The kitchen is busy, so the earliest is 7:15 PM.");
    }

    @Test
    void anEmptySlotAlwaysTakesABigOrder() {
        Quote q = QuoteService.quote(20, 200, null, at(18, 0), Map.of(), 36, ZONE);
        assertThat(q.promisedAt()).isEqualTo(at(18, 20));
    }

    @Test
    void aRequestedTimeThatFitsIsScheduledToFireAtDueMinusLead() {
        Quote q = QuoteService.quote(18, 30, at(19, 30), at(18, 0), Map.of(), 36, ZONE);
        assertThat(q.promisedAt()).isEqualTo(at(19, 30));
        assertThat(q.fireAt()).isEqualTo(at(19, 12));
        assertThat(q.scheduled()).isTrue();
        assertThat(q.requestedFits()).isTrue();
    }

    @Test
    void aFullRequestedSlotOffersTheNextFreeOne() {
        Map<Long, Integer> load = Map.of(at(19, 0) / QuoteService.SLOT, 36);
        Quote q = QuoteService.quote(18, 10, at(19, 0), at(18, 0), load, 36, ZONE);
        assertThat(q.requestedFits()).isFalse();
        assertThat(q.promisedAt()).isEqualTo(at(19, 15));
        assertThat(q.message()).isEqualTo("7:00 PM is full. The nearest is 7:15 PM.");
    }

    @Test
    void aRequestedTimeTooSoonGetsTheEarliest() {
        Quote q = QuoteService.quote(18, 10, at(18, 10), at(18, 0), Map.of(), 36, ZONE);
        assertThat(q.requestedFits()).isFalse();
        assertThat(q.promisedAt()).isEqualTo(at(18, 20));
        assertThat(q.scheduled()).isFalse();
    }
}
