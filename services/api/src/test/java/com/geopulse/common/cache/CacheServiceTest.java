package com.geopulse.common.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class CacheServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private CacheService cacheService;

    @BeforeEach
    void setUp() {
        cacheService = new CacheService(redisTemplate, new ObjectMapper());
    }

    @Test
    void getOrLoadShouldReturnCachedValueWithoutInvokingLoaderOnHit() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("cache:sample")).thenReturn("[\"plumbing\",\"electrical\"]");

        AtomicInteger loaderCalls = new AtomicInteger();
        List<String> result = cacheService.getOrLoad(
            "cache:sample",
            new TypeReference<>() {},
            Duration.ofMinutes(10),
            () -> {
                loaderCalls.incrementAndGet();
                return List.of("fallback");
            }
        );

        assertThat(result).containsExactly("plumbing", "electrical");
        assertThat(loaderCalls.get()).isZero();
        verify(valueOperations, never()).set(anyString(), anyString(), any());
    }

    @Test
    void getOrLoadShouldLoadAndCacheWithTtlOnMiss() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("cache:sample")).thenReturn(null);

        List<String> result = cacheService.getOrLoad(
            "cache:sample",
            new TypeReference<>() {},
            Duration.ofMinutes(10),
            () -> List.of("plumbing")
        );

        assertThat(result).containsExactly("plumbing");
        verify(valueOperations).set("cache:sample", "[\"plumbing\"]", Duration.ofMinutes(10));
    }

    @Test
    void evictShouldDeleteKeyFromRedis() {
        cacheService.evict("cache:sample");
        verify(redisTemplate).delete("cache:sample");
    }

    @Test
    void shouldFallbackGracefullyWhenRedisIsUnavailable() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("cache:sample")).thenThrow(new RedisConnectionFailureException("Redis down"));
        doThrow(new RedisConnectionFailureException("Redis down"))
            .when(valueOperations).set(eq("cache:sample"), anyString(), any(Duration.class));
        doThrow(new RedisConnectionFailureException("Redis down"))
            .when(redisTemplate).delete("cache:sample");

        List<String> loaded = cacheService.getOrLoad(
            "cache:sample",
            new TypeReference<>() {},
            Duration.ofMinutes(5),
            () -> List.of("db-fallback")
        );
        Optional<List> directGet = cacheService.get("cache:sample", List.class);
        cacheService.evict("cache:sample");

        assertThat(loaded).containsExactly("db-fallback");
        assertThat(directGet).isEmpty();
    }
}
