package com.geopulse.provider.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.common.config.GeoPulseProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
class ProviderHotGeoCacheTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private HashOperations<String, Object, Object> hashOperations;
    @Mock
    private SetOperations<String, String> setOperations;

    private ProviderHotGeoCache hotGeoCache;

    @BeforeEach
    void setUp() {
        GeoPulseProperties props = new GeoPulseProperties(
            new GeoPulseProperties.Cors(List.of("http://localhost:5173")),
            new GeoPulseProperties.Security(
                new GeoPulseProperties.Security.Jwt("0123456789abcdef0123456789abcdef0123456789abcdef", 900, 604800),
                new GeoPulseProperties.Security.Cookie(false, "Lax")
            ),
            new GeoPulseProperties.Discovery(300, 5.0, 25.0),
            new GeoPulseProperties.Location(15, 50.0, 300),
            new GeoPulseProperties.Outbox(1000, 50, 5),
            new GeoPulseProperties.Kafka(new GeoPulseProperties.Kafka.Topics("b", "p", "l", "a"))
        );
        hotGeoCache = new ProviderHotGeoCache(redisTemplate, props);
    }

    @Test
    void updateHotLocationShouldStoreHashAndBucketsWithConfiguredTtl() {
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        Instant updatedAt = Instant.parse("2026-12-07T06:00:00Z");

        when(redisTemplate.opsForHash()).thenReturn(hashOperations);
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        when(hashOperations.get(ProviderHotGeoCache.locationKey(providerId), "updatedAt")).thenReturn(null);
        when(hashOperations.get(ProviderHotGeoCache.locationKey(providerId), "geohash")).thenReturn(null);

        hotGeoCache.updateHotLocation(providerId, List.of(categoryId), 12.9716, 77.5946, "tdr1y9t", updatedAt);

        String locKey = ProviderHotGeoCache.locationKey(providerId);
        verify(hashOperations).putAll(eq(locKey), any(Map.class));
        verify(redisTemplate).expire(locKey, Duration.ofSeconds(300));
        verify(setOperations).add(ProviderHotGeoCache.bucketKey(categoryId, "tdr1y9"), providerId.toString());
        verify(redisTemplate).expire(ProviderHotGeoCache.bucketKey(categoryId, "tdr1y9"), Duration.ofSeconds(600));
    }

    @Test
    void getHotLocationShouldParseStoredFieldsAndDegradeGracefullyOnRedisError() {
        UUID providerId = UUID.randomUUID();
        String locKey = ProviderHotGeoCache.locationKey(providerId);
        Instant updatedAt = Instant.parse("2026-12-07T06:00:00Z");

        when(redisTemplate.opsForHash()).thenReturn(hashOperations);
        when(hashOperations.entries(locKey)).thenReturn(Map.of(
            "lat", "12.9716",
            "lng", "77.5946",
            "geohash", "tdr1y9t",
            "updatedAt", updatedAt.toString()
        ));

        Optional<ProviderHotGeoCache.HotLocation> loaded = hotGeoCache.getHotLocation(providerId);
        assertThat(loaded).isPresent();
        assertThat(loaded.get().lat()).isEqualTo(12.9716);
        assertThat(loaded.get().updatedAt()).isEqualTo(updatedAt);

        when(hashOperations.entries(locKey)).thenThrow(new RuntimeException("Redis down"));
        assertThat(hotGeoCache.getHotLocation(providerId)).isEmpty();
    }

    @Test
    void updateHotLocationIfNewerShouldNotOverwriteNewerTimestampInRedis() {
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        Instant newer = Instant.parse("2026-12-07T06:05:00Z");
        Instant older = Instant.parse("2026-12-07T06:04:00Z");

        when(redisTemplate.opsForHash()).thenReturn(hashOperations);
        when(hashOperations.get(ProviderHotGeoCache.locationKey(providerId), "updatedAt"))
            .thenReturn(newer.toString());

        boolean updated = hotGeoCache.updateHotLocationIfNewer(
            providerId,
            List.of(categoryId),
            12.9700,
            77.5900,
            "tdr1y9s",
            older
        );

        assertThat(updated).isFalse();
        verify(hashOperations, never()).putAll(any(), any());
    }

    @Test
    void removeHotLocationShouldDeleteLocationHashAndBucketMemberships() {
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String locKey = ProviderHotGeoCache.locationKey(providerId);

        when(redisTemplate.opsForHash()).thenReturn(hashOperations);
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        when(hashOperations.get(locKey, "geohash")).thenReturn("tdr1y9t");

        hotGeoCache.removeHotLocation(providerId, List.of(categoryId));

        verify(setOperations).remove(ProviderHotGeoCache.bucketKey(categoryId, "tdr1"), providerId.toString());
        verify(setOperations).remove(ProviderHotGeoCache.bucketKey(categoryId, "tdr1y"), providerId.toString());
        verify(setOperations).remove(ProviderHotGeoCache.bucketKey(categoryId, "tdr1y9"), providerId.toString());
        verify(redisTemplate).delete(locKey);
    }

    @Test
    void findCandidateProviderIdsShouldReturnEmptyWhenRedisIsUnavailable() {
        UUID categoryId = UUID.randomUUID();
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        when(setOperations.members(ProviderHotGeoCache.bucketKey(categoryId, "tdr1y")))
            .thenThrow(new RuntimeException("Redis down"));

        Optional<Set<UUID>> candidates = hotGeoCache.findCandidateProviderIds(categoryId, List.of("tdr1y"));

        assertThat(candidates).isEmpty();
    }
}
