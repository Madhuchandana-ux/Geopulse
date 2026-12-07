package com.geopulse.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.identity.entity.UserRole;
import io.jsonwebtoken.JwtException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

    private static final String TEST_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private GeoPulseProperties props(String secret, long accessTtl) {
        return new GeoPulseProperties(
            new GeoPulseProperties.Cors(List.of("http://localhost:5173")),
            new GeoPulseProperties.Security(
                new GeoPulseProperties.Security.Jwt(secret, accessTtl, 604800),
                new GeoPulseProperties.Security.Cookie(false, "Lax")
            ),
            new GeoPulseProperties.Discovery(300, 5.0, 25.0),
            new GeoPulseProperties.Location(15, 50.0, 300),
            new GeoPulseProperties.Outbox(1000, 50, 5),
            new GeoPulseProperties.Kafka(new GeoPulseProperties.Kafka.Topics("b", "p", "l", "a"))
        );
    }

    @Test
    void shouldRejectWeakSecret() {
        assertThatThrownBy(() -> new JwtService(props("short-secret", 900)))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldGenerateAndParseValidAccessToken() {
        JwtService jwtService = new JwtService(props(TEST_SECRET, 900));
        UUID userId = UUID.randomUUID();

        String token = jwtService.generateAccessToken(userId, "asha@example.com", UserRole.CUSTOMER);
        AuthenticatedUser parsed = jwtService.parseAndValidate(token);

        assertThat(parsed.userId()).isEqualTo(userId);
        assertThat(parsed.email()).isEqualTo("asha@example.com");
        assertThat(parsed.role()).isEqualTo(UserRole.CUSTOMER);
    }

    @Test
    void shouldRejectTamperedToken() {
        JwtService jwtService = new JwtService(props(TEST_SECRET, 900));
        String token = jwtService.generateAccessToken(UUID.randomUUID(), "asha@example.com", UserRole.PROVIDER);
        String tampered = token.substring(0, token.length() - 4) + "zzzz";

        assertThatThrownBy(() -> jwtService.parseAndValidate(tampered))
            .isInstanceOf(JwtException.class);
    }

    @Test
    void shouldRejectExpiredToken() {
        JwtService jwtService = new JwtService(props(TEST_SECRET, -10));
        String token = jwtService.generateAccessToken(UUID.randomUUID(), "asha@example.com", UserRole.CUSTOMER);

        assertThatThrownBy(() -> jwtService.parseAndValidate(token))
            .isInstanceOf(JwtException.class);
    }
}
