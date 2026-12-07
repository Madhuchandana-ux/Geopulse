package com.geopulse.common.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "geopulse")
public record GeoPulseProperties(
    Cors cors,
    Security security,
    Discovery discovery,
    Location location,
    Outbox outbox,
    Kafka kafka
) {
    public record Cors(List<String> allowedOrigins) {
        public Cors {
            allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
        }
    }

    public record Security(Jwt jwt, Cookie cookie) {
        public record Jwt(String secret, long accessTokenTtlSeconds, long refreshTokenTtlSeconds) {}
        public record Cookie(boolean secure, String sameSite) {}
    }

    public record Discovery(long staleLocationSeconds, double defaultRadiusKm, double maxRadiusKm) {}

    public record Location(long checkpointMinIntervalSeconds, double checkpointMinDistanceMeters, long redisTtlSeconds) {}

    public record Outbox(long pollIntervalMs, int batchSize, int maxRetries) {}

    public record Kafka(Topics topics) {
        public record Topics(String bookingEvents, String providerEvents, String locationEvents, String adminEvents) {}
    }
}
