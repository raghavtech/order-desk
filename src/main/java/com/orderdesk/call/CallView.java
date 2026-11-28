package com.orderdesk.call;

import java.util.List;

/** A call as the screens see it: where it is, what's on the order so far, and what's been said. */
public record CallView(String id, String channel, String callerPhone, String language, long startedAt, String stage, boolean ended,
                       String handoffReason, Long handoffAt, String customerName, List<String> cart, long totalCents, String orderId,
                       Integer orderNumber, List<Turn> turns) {

    public record Turn(int seq, long at, String speaker, String text, String path, List<String> trace, Long millis) {}
}
