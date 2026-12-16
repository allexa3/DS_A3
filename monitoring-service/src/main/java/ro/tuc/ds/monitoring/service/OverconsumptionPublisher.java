package ro.tuc.ds.monitoring.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ro.tuc.ds.monitoring.config.Json;
import ro.tuc.ds.monitoring.dto.OverconsumptionEvent;
import ro.tuc.ds.monitoring.entity.DeviceRef;

import java.time.Instant;

/** Publishes the overconsumption notifications that the WebSocket service pushes to the browsers. */
@Component
public class OverconsumptionPublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(OverconsumptionPublisher.class);

    private final RabbitTemplate rabbit;
    private final TopicExchange exchange;
    private final String routingKey;

    public OverconsumptionPublisher(@Qualifier("syncRabbitTemplate") RabbitTemplate rabbit,
                                    @Qualifier("syncExchange") TopicExchange exchange,
                                    @Value("${app.rabbit.sync.notification-key}") String routingKey) {
        this.rabbit = rabbit;
        this.exchange = exchange;
        this.routingKey = routingKey;
    }

    public void publish(DeviceRef device, Instant hourStart, double totalKwh) {
        OverconsumptionEvent event = new OverconsumptionEvent("OVERCONSUMPTION", device.getDeviceId().toString(),
                device.getName(), device.getUserId() == null ? null : device.getUserId().toString(),
                hourStart.toString(), Math.round(totalKwh * 10000.0) / 10000.0, device.getMaxConsumption(),
                Instant.now().toString());
        try {
            rabbit.convertAndSend(exchange.getName(), routingKey, Json.write(event));
            LOGGER.warn("[notification] overconsumption of device {}: {} kWh > {} kWh (hour {}) published as {}",
                    device.getDeviceId(), event.totalKwh(), event.maxConsumption(), hourStart, routingKey);
        } catch (AmqpException e) {
            // a lost alert must never make the reading itself fail
            LOGGER.error("[notification] could not publish the overconsumption alert of {}: {}", device.getDeviceId(), e.getMessage());
        }
    }
}
