package com.algologs.config;

import java.util.regex.Pattern;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * STOMP over WebSocket at {@code /ws} (SockJS fallback) with an in-memory broker for {@code /topic}. Progress
 * events go to {@code /topic/analyses/{publicId}}. Only the server publishes: client {@code SEND}s to {@code /topic}
 * are dropped so nobody can inject fake events, and only a single job's topic can be subscribed to.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private static final Pattern JOB_TOPIC =
            Pattern.compile("/topic/analyses/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private final AnalysisProperties properties;

    public WebSocketConfig(AnalysisProperties properties) {
        this.properties = properties;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns(properties.cors().allowedOrigins().toArray(String[]::new))
                .withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
                String destination = accessor.getDestination();
                if (destination == null) {
                    return message;
                }
                if (StompCommand.SEND.equals(accessor.getCommand()) && destination.startsWith("/topic")) {
                    return null; // drop: topics are server-to-client only
                }
                // The broker matches patterns, so /topic/** would deliver everyone's results.
                if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())
                        && !JOB_TOPIC.matcher(destination).matches()) {
                    return null;
                }
                return message;
            }
        });
    }
}
