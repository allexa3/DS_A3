package ro.tuc.ds.lb.config;

import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ro.tuc.ds.lb.ring.ConsistentHashRing;

import java.util.ArrayList;
import java.util.List;

/**
 * Topology on the Data Collection Broker:
 * <pre>
 *   device-measurements  --(this service)-->  ingest.queue.1 ... ingest.queue.N  --> Monitoring replica 1 ... N
 * </pre>
 */
@Configuration
public class RabbitConfig {

    /** The queue the Device Data Simulator writes to. Same arguments as the simulator's declaration. */
    @Bean
    public Queue deviceMeasurementsQueue(@Value("${app.lb.source-queue}") String name) {
        return new Queue(name, true);
    }

    /** One durable ingest queue per Monitoring replica; declared here so they exist before any replica starts. */
    @Bean
    public Declarables ingestQueues(@Value("${app.lb.replicas}") int replicas,
                                    @Value("${app.lb.ingest-queue-prefix}") String prefix) {
        List<Queue> queues = new ArrayList<>();
        for (int i = 1; i <= replicas; i++) {
            queues.add(new Queue(prefix + i, true));
        }
        return new Declarables(queues);
    }

    @Bean
    public ConsistentHashRing ring(@Value("${app.lb.replicas}") int replicas,
                                   @Value("${app.lb.virtual-nodes}") int virtualNodes,
                                   @Value("${app.lb.weights:}") String weights) {
        int[] parsed = null;
        if (weights != null && !weights.isBlank()) {
            String[] parts = weights.split(",");
            parsed = new int[parts.length];
            for (int i = 0; i < parts.length; i++) {
                parsed[i] = Integer.parseInt(parts[i].trim());
            }
        }
        return new ConsistentHashRing(replicas, virtualNodes, parsed);
    }
}
