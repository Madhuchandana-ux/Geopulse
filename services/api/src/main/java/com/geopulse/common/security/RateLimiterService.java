package com.geopulse.common.security;

import com.geopulse.common.exception.RateLimitExceededException;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis-backed fixed-window rate limiter with graceful degradation when Redis is unavailable.
 */
@Service
public class RateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterService.class);

    private final StringRedisTemplate redisTemplate;

    public RateLimiterService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void checkLimit(String scope, String identifier, int maxRequests, Duration window) {
        long bucket = System.currentTimeMillis() / window.toMillis();
        String key = "rl:" + scope + ":" + identifier + ":" + bucket;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, window);
            }
            if (count != null && count > maxRequests) {
                throw new RateLimitExceededException("Too many requests for " + scope + ". Please retry shortly.");
            }
        } catch (RateLimitExceededException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Rate limiter skipped due to Redis error on scope={}: {}", scope, ex.getMessage());
        }
    }
}
