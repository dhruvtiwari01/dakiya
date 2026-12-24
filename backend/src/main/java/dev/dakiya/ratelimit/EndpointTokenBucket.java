package dev.dakiya.ratelimit;

import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
public class EndpointTokenBucket {
    private static final DefaultRedisScript<List> CONSUME = new DefaultRedisScript<>("""
            local capacity = tonumber(ARGV[1])
            local refill = tonumber(ARGV[2])
            local clock = redis.call('TIME')
            local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
            local tokens = tonumber(redis.call('HGET', KEYS[1], 'tokens'))
            local last = tonumber(redis.call('HGET', KEYS[1], 'updated'))
            if tokens == nil then tokens = capacity end
            if last == nil then last = now end
            tokens = math.min(capacity, tokens + math.max(0, now - last) * refill / 1000)
            local allowed = 0
            local wait = 0
            if tokens >= 1 then
                tokens = tokens - 1
                allowed = 1
            else
                wait = math.ceil((1 - tokens) / refill * 1000)
            end
            redis.call('HSET', KEYS[1], 'tokens', tokens, 'updated', now)
            redis.call('PEXPIRE', KEYS[1], math.min(86400000, math.max(1000, math.ceil(capacity / refill * 2000))))
            return {allowed, wait}
            """, List.class);

    private final StringRedisTemplate redis;

    public EndpointTokenBucket(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public Decision tryConsume(UUID endpointId, int capacity, double refillPerSecond) {
        List<?> response = redis.execute(CONSUME, List.of("dakiya:rate-limit:endpoint:" + endpointId),
                Integer.toString(capacity), Double.toString(refillPerSecond));
        if (response == null || response.size() != 2) throw new IllegalStateException("Rate limiter returned no decision");
        long allowed = ((Number) response.getFirst()).longValue();
        long waitMs = ((Number) response.get(1)).longValue();
        return new Decision(allowed == 1, waitMs);
    }

    public record Decision(boolean allowed, long waitMs) { }
}
