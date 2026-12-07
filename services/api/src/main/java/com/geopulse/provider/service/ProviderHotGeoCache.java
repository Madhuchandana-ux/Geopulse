package com.geopulse.provider.service;

import com.geopulse.common.config.GeoPulseProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Manages ephemeral hot provider coordinates and geohash category buckets in Redis.
 * All operations degrade gracefully if Redis is unreachable.
 */
@Service
public class ProviderHotGeoCache {

    private static final Logger log = LoggerFactory.getLogger(ProviderHotGeoCache.class);
    private static final int[] INDEX_PRECISIONS = {4, 5, 6};

    public record HotLocation(double lat, double lng, String geohash, Instant updatedAt) {}

    private final StringRedisTemplate redisTemplate;
    private final GeoPulseProperties properties;
    private final ConcurrentHashMap<UUID, ReentrantLock> providerLocks = new ConcurrentHashMap<>();

    public ProviderHotGeoCache(StringRedisTemplate redisTemplate, GeoPulseProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    public void updateHotLocation(
        UUID providerId,
        Collection<UUID> categoryIds,
        double latitude,
        double longitude,
        String geohash7,
        Instant updatedAt
    ) {
        updateHotLocationIfNewer(providerId, categoryIds, latitude, longitude, geohash7, updatedAt);
    }

    /**
     * Atomically checks (within this JVM per provider) whether Redis already holds a strictly newer
     * location timestamp, preventing out-of-order concurrent pings from regressing Redis state.
     *
     * @return {@code true} if the update was applied (or Redis was unavailable), {@code false} if a newer position exists.
     */
    public boolean updateHotLocationIfNewer(
        UUID providerId,
        Collection<UUID> categoryIds,
        double latitude,
        double longitude,
        String geohash7,
        Instant updatedAt
    ) {
        ReentrantLock lock = providerLocks.computeIfAbsent(providerId, id -> new ReentrantLock());
        lock.lock();
        String locKey = locationKey(providerId);
        Duration ttl = Duration.ofSeconds(properties.location().redisTtlSeconds());
        try {
            Object existingUpdatedAtObj = redisTemplate.opsForHash().get(locKey, "updatedAt");
            if (existingUpdatedAtObj != null) {
                Instant existingUpdatedAt = Instant.parse(existingUpdatedAtObj.toString());
                if (existingUpdatedAt.isAfter(updatedAt)) {
                    return false;
                }
            }

            Object oldGeohashObj = redisTemplate.opsForHash().get(locKey, "geohash");
            String oldGeohash = oldGeohashObj != null ? oldGeohashObj.toString() : null;

            if (oldGeohash != null && !oldGeohash.equals(geohash7)) {
                removeFromBuckets(providerId, categoryIds, oldGeohash);
            }

            Map<String, String> fields = new HashMap<>();
            fields.put("lat", Double.toString(latitude));
            fields.put("lng", Double.toString(longitude));
            fields.put("geohash", geohash7);
            fields.put("updatedAt", updatedAt.toString());
            redisTemplate.opsForHash().putAll(locKey, fields);
            redisTemplate.expire(locKey, ttl);

            for (UUID categoryId : categoryIds) {
                for (int precision : INDEX_PRECISIONS) {
                    if (geohash7.length() >= precision) {
                        String bKey = bucketKey(categoryId, geohash7.substring(0, precision));
                        redisTemplate.opsForSet().add(bKey, providerId.toString());
                        redisTemplate.expire(bKey, ttl.plusMinutes(5));
                    }
                }
            }
            return true;
        } catch (Exception ex) {
            log.warn("Failed updating Redis hot location for providerId={}: {}", providerId, ex.getMessage());
            return true;
        } finally {
            lock.unlock();
        }
    }

    public void removeHotLocation(UUID providerId, Collection<UUID> categoryIds) {
        String locKey = locationKey(providerId);
        try {
            Object oldGeohashObj = redisTemplate.opsForHash().get(locKey, "geohash");
            if (oldGeohashObj != null) {
                removeFromBuckets(providerId, categoryIds, oldGeohashObj.toString());
            }
            redisTemplate.delete(locKey);
        } catch (Exception ex) {
            log.warn("Failed removing Redis hot location for providerId={}: {}", providerId, ex.getMessage());
        }
    }

    public Optional<Set<UUID>> findCandidateProviderIds(UUID categoryId, List<String> geohashCells) {
        try {
            Set<UUID> candidateIds = new LinkedHashSet<>();
            for (String cell : geohashCells) {
                Set<String> members = redisTemplate.opsForSet().members(bucketKey(categoryId, cell));
                if (members != null) {
                    for (String member : members) {
                        candidateIds.add(UUID.fromString(member));
                    }
                }
            }
            return Optional.of(candidateIds);
        } catch (Exception ex) {
            log.warn("Redis bucket lookup failed for categoryId={}: {}", categoryId, ex.getMessage());
            return Optional.empty();
        }
    }

    public Optional<HotLocation> getHotLocation(UUID providerId) {
        try {
            Map<Object, Object> entries = redisTemplate.opsForHash().entries(locationKey(providerId));
            if (entries == null || entries.isEmpty()) {
                return Optional.empty();
            }
            double lat = Double.parseDouble(entries.get("lat").toString());
            double lng = Double.parseDouble(entries.get("lng").toString());
            String geohash = entries.get("geohash").toString();
            Instant updatedAt = Instant.parse(entries.get("updatedAt").toString());
            return Optional.of(new HotLocation(lat, lng, geohash, updatedAt));
        } catch (Exception ex) {
            log.debug("Redis hot location read failed for providerId={}: {}", providerId, ex.getMessage());
            return Optional.empty();
        }
    }

    private void removeFromBuckets(UUID providerId, Collection<UUID> categoryIds, String geohash) {
        for (UUID categoryId : categoryIds) {
            for (int precision : INDEX_PRECISIONS) {
                if (geohash.length() >= precision) {
                    String bKey = bucketKey(categoryId, geohash.substring(0, precision));
                    redisTemplate.opsForSet().remove(bKey, providerId.toString());
                }
            }
        }
    }

    public static String locationKey(UUID providerId) {
        return "geo:provider:loc:" + providerId;
    }

    public static String bucketKey(UUID categoryId, String geohashPrefix) {
        return "geo:bucket:" + categoryId + ":" + geohashPrefix;
    }
}
