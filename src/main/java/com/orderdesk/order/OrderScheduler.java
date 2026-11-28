package com.orderdesk.order;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Sends scheduled orders to the kitchen at their fire time, checking every 15 seconds. */
@Component
public class OrderScheduler {
    private final OrderService orders;

    public OrderScheduler(OrderService orders) {
        this.orders = orders;
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 5_000)
    public void fire() {
        orders.fireDue(System.currentTimeMillis());
    }
}
