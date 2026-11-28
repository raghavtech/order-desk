package com.orderdesk;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OrderDeskApplication {
    private static final Logger log = LoggerFactory.getLogger(OrderDeskApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(OrderDeskApplication.class, args);
    }

    @EventListener
    public void ready(ApplicationReadyEvent event) {
        log.info("Order Desk is ready at http://localhost:{}", event.getApplicationContext().getEnvironment().getProperty("local.server.port"));
    }
}
