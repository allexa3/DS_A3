package ro.tuc.ds.support.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Synchronization Broker: the durable queue {@code chat.customer-support.inbound} receives the {@code chat.inbound}
 * events of the WebSocket service. All replicas of this service read it (competing consumers: each message is handled
 * by exactly one replica). Answers are published with the routing key {@code chat.outbound}.
 */
@Configuration
public class RabbitConfig {

    @Bean
    public TopicExchange syncExchange(@Value("${app.rabbit.exchange}") String name) {
        return new TopicExchange(name, true, false);
    }

    @Bean
    public Queue chatInboundQueue(@Value("${app.rabbit.chat-inbound-queue}") String name) {
        return new Queue(name, true);
    }

    @Bean
    public Binding chatInboundBinding(Queue chatInboundQueue, TopicExchange syncExchange) {
        return BindingBuilder.bind(chatInboundQueue).to(syncExchange).with("chat.inbound");
    }
}
