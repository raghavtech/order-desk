package com.orderdesk.order;

/**
 * A pickup time for an order, from the kitchen's load.
 *
 * @param promisedAt   when the order will be ready
 * @param fireAt       when it should go to the kitchen
 * @param scheduled    true when it waits before going to the kitchen (a later pickup time)
 * @param requestedFits for a requested time: whether it fits; null for "as soon as possible"
 * @param message      a sentence for the person taking the order, such as "7:00 is full. 7:15 is the nearest."
 */
public record Quote(long promisedAt, long fireAt, int leadMinutes, int workMinutes, boolean scheduled,
                    Boolean requestedFits, String message) {}
