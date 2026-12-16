package ro.tuc.ds.lb.ring;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;

/**
 * Consistent hash ring with virtual nodes and optional weights.
 *
 * <p>Every replica (1..N) is placed on the ring {@code virtualNodes * weight} times; a key (the device id) is served by
 * the first replica found clockwise from the key's hash. Properties that matter for this system:
 * <ul>
 *   <li><b>stickiness</b> - a device is always routed to the same replica, so its hourly totals are only ever updated
 *       by one consumer (no write races, readings of a device are processed in order);</li>
 *   <li><b>even spread</b> - the virtual nodes smooth the distribution;</li>
 *   <li><b>minimal re-mapping</b> - changing the number of replicas moves only about 1/N of the devices.</li>
 * </ul>
 * The ring is immutable after construction, so it is safe to share between listener threads.
 */
public final class ConsistentHashRing {

    private final TreeMap<Long, Integer> ring = new TreeMap<>();
    private final int replicas;

    /**
     * @param replicas     number of replicas; they are numbered 1..replicas (the Swarm task slots)
     * @param virtualNodes virtual nodes per replica for weight 1
     * @param weights      optional relative weight per replica (index 0 = replica 1); null or too short = weight 1
     */
    public ConsistentHashRing(int replicas, int virtualNodes, int[] weights) {
        if (replicas < 1) {
            throw new IllegalArgumentException("at least one replica is required");
        }
        if (virtualNodes < 1) {
            throw new IllegalArgumentException("virtualNodes must be >= 1");
        }
        this.replicas = replicas;
        for (int replica = 1; replica <= replicas; replica++) {
            int weight = weights != null && replica <= weights.length ? Math.max(1, weights[replica - 1]) : 1;
            for (int v = 0; v < virtualNodes * weight; v++) {
                ring.put(hash("replica-" + replica + "#" + v), replica);
            }
        }
    }

    public int replicaCount() {
        return replicas;
    }

    /** @return the replica number (1..replicas) responsible for the key */
    public int replicaFor(String key) {
        Map.Entry<Long, Integer> entry = ring.ceilingEntry(hash(key));
        return (entry != null ? entry : ring.firstEntry()).getValue();
    }

    /** First 8 bytes of SHA-256 as a long: stable across JVMs and restarts (unlike String.hashCode distribution). */
    static long hash(String value) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (d[i] & 0xFF);
            }
            return h;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
