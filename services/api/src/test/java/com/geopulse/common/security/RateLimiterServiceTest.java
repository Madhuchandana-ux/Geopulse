package com.geopulse.common.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.common.exception.RateLimitExceededException;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class RateLimiterServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private RateLimiterService rateLimiterService;

    @BeforeEach
    void setUp() {
        rateLimiterService = new RateLimiterService(redisTemplate);
    }

    @Test
    void checkLimitShouldSetExpiryOnFirstHitAndAllowUpToThreshold() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(1L, 3L);

        Duration window = Duration.ofMinutes(1);
        assertThatCode(() -> rateLimiterService.checkLimit("auth-login", "user@example.com", 3, window))
            .doesNotThrowAnyException();
        assertThatCode(() -> rateLimiterService.checkLimit("auth-login", "user@example.com", 3, window))
            .doesNotThrowAnyException();

        verify(redisTemplate).expire(anyString(), eq(window));
    }

    @Test
    void checkLimitShouldThrowWhenCountExceedsMaxRequests() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(4L);

        assertThatThrownBy(() -> rateLimiterService.checkLimit("auth-login", "user@example.com", 3, Duration.ofMinutes(1)))
            .isInstanceOf(RateLimitExceededException.class)
            .hasMessageContaining("Too many requests");

        verify(redisTemplate, never()).expire(anyString(), eq(Duration.ofMinutes(1)));
    }

    @Test
    void checkLimitShouldAllowRequestGracefullyWhenRedisIsUnavailable() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString()))
            .thenThrow(new RedisConnectionFailureException("Redis down"));

        assertThatCode(() -> rateLimiterService.checkLimit("nearby-search", "cust-1", 60, Duration.ofMinutes(1)))
            .doesNotThrowAnyException();
    }
}
