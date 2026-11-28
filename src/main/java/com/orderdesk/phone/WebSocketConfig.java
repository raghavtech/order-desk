package com.orderdesk.phone;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final MediaStreams streams;

    public WebSocketConfig(MediaStreams streams) {
        this.streams = streams;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Twilio doesn't send an Origin header; the stream is checked by its one-time token instead.
        registry.addHandler(streams, "/twilio/media").setAllowedOrigins("*");
    }
}
