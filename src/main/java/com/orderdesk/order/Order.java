package com.orderdesk.order;

import java.util.List;

/** An order as the screens see it. */
public record Order(String id, int number, String day, Channel channel, State state, String customerId,
                    String customerName, String phone, String allergyNote, String notes, Long requestedAt,
                    long promisedAt, long fireAt, int leadMinutes, int workMinutes, long placedAt, Long startedAt,
                    Long readyAt, Long pickedUpAt, Long cancelledAt, String cancelReason, Long changedAt,
                    long subtotalCents, long taxCents, long totalCents, Payment paymentState, String createdBy,
                    String callId, long updatedAt, List<Line> lines, List<Cart.AllergyWarning> allergyWarnings, Long readySmsAt) {

    public enum Channel { COUNTER, STAFF_PHONE, AI_PHONE, WEB }

    public enum State {
        SCHEDULED, PLACED, IN_PROGRESS, READY, PICKED_UP, CANCELLED, NO_SHOW;

        /** Waiting for or in the kitchen. */
        public boolean open() {
            return this == SCHEDULED || this == PLACED || this == IN_PROGRESS;
        }
    }

    public enum Payment { UNPAID, LINK_SENT, PAID, PAID_AT_COUNTER }

    public record Line(String id, int lineNo, String itemId, String name, int qty, long unitPriceCents,
                       List<Cart.LineModifier> modifiers, long lineTotalCents, String note, String stationId,
                       String stationName, List<String> allergens, int prepMinutes) {}

    public record Event(String id, long at, String actorType, String actorId, String actorName, String type,
                        String fromState, String toState, String detail) {}
}
