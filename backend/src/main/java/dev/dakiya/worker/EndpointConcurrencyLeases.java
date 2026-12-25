package dev.dakiya.worker;

import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
public class EndpointConcurrencyLeases {
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            local now = tonumber(redis.call('TIME')[1]) * 1000 + math.floor(tonumber(redis.call('TIME')[2]) / 1000)
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)
            if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then return 0 end
            redis.call('ZADD', KEYS[1], now + tonumber(ARGV[3]), ARGV[1])
            redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[3]) * 2)
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "return redis.call('ZREM', KEYS[1], ARGV[1])", Long.class);
    private final StringRedisTemplate redis;

    public EndpointConcurrencyLeases(StringRedisTemplate redis) { this.redis = redis; }

    public boolean acquire(UUID endpointId, UUID deliveryId, int limit, long leaseMs) {
        Long result = redis.execute(ACQUIRE, List.of(key(endpointId)), deliveryId.toString(), Integer.toString(limit), Long.toString(leaseMs));
        return result != null && result == 1;
    }

    public void release(UUID endpointId, UUID deliveryId) {
        redis.execute(RELEASE, List.of(key(endpointId)), deliveryId.toString());
    }

    private String key(UUID endpointId) { return "dakiya:concurrency:endpoint:" + endpointId; }
}
