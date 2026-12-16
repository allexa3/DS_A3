package ro.tuc.ds.ws.config;

import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Synchronization Broker topology of the WebSocket service.
 * <ul>
 *   <li>{@code realtimeQueue}: exclusive, auto-delete queue that belongs to THIS replica only. Every replica gets a copy
 *       of each {@code chat.outbound} and {@code notification.*} message (publish/subscribe) because the browser it must
 *       reach may be connected to any replica; each replica delivers only to its own sessions.</li>
 *   <li>{@code chat.customer-support.inbound}: durable queue read by the Customer Support service (competing consumers).
 *       It is declared here too, so chat messages are not lost if this service starts before the Customer Support one.</li>
 * </ul>
 */
@Configuration
public class RabbitConfig {

    @Bean
    public TopicExchange syncExchange(@Value("${app.rabbit.exchange}") String name) {
        return new TopicExchange(name, true, false);
    }

    @Bean
    public Queue realtimeQueue() {
        return new AnonymousQueue();
    }

    @Bean
    public Binding chatOutboundBinding(@Qualifier("realtimeQueue") Queue realtimeQueue, TopicExchange syncExchange) {
        return BindingBuilder.bind(realtimeQueue).to(syncExchange).with("chat.outbound");
    }

    @Bean
    public Binding notificationBinding(@Qualifier("realtimeQueue") Queue realtimeQueue, TopicExchange syncExchange) {
        return BindingBuilder.bind(realtimeQueue).to(syncExchange).with("notification.*");
    }

    @Bean
    public Queue chatInboundQueue(@Value("${app.rabbit.chat-inbound-queue}") String name) {
        return new Queue(name, true);
    }
    
    @Bean
    public Binding chatInboundBinding(@Qualifier("chatInboundQueue") Queue chatInboundQueue, TopicExchange syncExchange) {
        return BindingBuilder.bind(chatInboundQueue).to(syncExchange).with("chat.inbound");
    }
}
