package com.geopulse.identity.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.GlobalExceptionHandler;
import com.geopulse.common.security.JwtAuthenticationFilter;
import com.geopulse.common.security.JwtService;
import com.geopulse.common.security.SecurityConfig;
import com.geopulse.identity.dto.AuthResponse;
import com.geopulse.identity.dto.UserSummaryDto;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.service.AuthService;
import io.micrometer.tracing.Tracer;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@Import({
    SecurityConfig.class,
    JwtAuthenticationFilter.class,
    JwtService.class,
    GlobalExceptionHandler.class,
    AuthControllerWebMvcTest.TestConfig.class
})
class AuthControllerWebMvcTest {

    @TestConfiguration
    static class TestConfig {
        @Bean
        GeoPulseProperties geoPulseProperties() {
            return new GeoPulseProperties(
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
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private Tracer tracer;

    @Test
    void registerShouldReturnCreatedAndHttpOnlyCookie() throws Exception {
        UUID id = UUID.randomUUID();
        var summary = new UserSummaryDto(id, "asha@example.com", "Asha Verma", null, UserRole.CUSTOMER, UserStatus.ACTIVE, Instant.now());
        var session = new AuthService.IssuedSession(new AuthResponse("jwt-token", 900, summary), "opaque-refresh");
        when(authService.register(any(), any(), any())).thenReturn(session);

        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "email": "asha@example.com",
                      "password": "StrongPassword!123",
                      "fullName": "Asha Verma",
                      "role": "CUSTOMER"
                    }
                    """))
            .andExpect(status().isCreated())
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("geopulse_refresh_token=opaque-refresh")))
            .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
            .andExpect(jsonPath("$.accessToken").value("jwt-token"))
            .andExpect(jsonPath("$.user.email").value("asha@example.com"));
    }

    @Test
    void registerShouldReturnProblemDetailOnValidationFailure() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "email": "not-an-email",
                      "password": "123",
                      "fullName": "A",
                      "role": "CUSTOMER"
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.violations").isArray());
    }

    @Test
    void refreshShouldRejectDisallowedOriginAndRefererForCsrfProtection() throws Exception {
        mockMvc.perform(post("/api/v1/auth/refresh")
                .header(HttpHeaders.ORIGIN, "https://evil.example.com"))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/refresh")
                .header(HttpHeaders.REFERER, "https://evil.example.com/csrf.html"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("CSRF_REFERER_MISMATCH"));

        mockMvc.perform(post("/api/v1/auth/refresh")
                .header(HttpHeaders.REFERER, "about:blank"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("CSRF_REFERER_INVALID"));

        mockMvc.perform(post("/api/v1/auth/logout")
                .header(HttpHeaders.ORIGIN, "https://evil.example.com"))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/auth/logout")
                .header(HttpHeaders.REFERER, "https://evil.example.com/csrf.html"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("CSRF_REFERER_MISMATCH"));
    }

    @Test
    void meShouldRequireAuthenticationAndAcceptValidJwtAndEmitSecurityHeaders() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("X-Frame-Options", "DENY"))
            .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        UUID userId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(userId, "asha@example.com", UserRole.CUSTOMER);
        when(authService.getCurrentUser(userId))
            .thenReturn(new UserSummaryDto(userId, "asha@example.com", "Asha Verma", null, UserRole.CUSTOMER, UserStatus.ACTIVE, Instant.now()));

        mockMvc.perform(get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("asha@example.com"));
    }

    @Test
    void loginShouldIgnoreRawSpoofedXForwardedForAndUseRemoteAddr() throws Exception {
        UUID id = UUID.randomUUID();
        var summary = new UserSummaryDto(id, "asha@example.com", "Asha Verma", null, UserRole.CUSTOMER, UserStatus.ACTIVE, Instant.now());
        var session = new AuthService.IssuedSession(new AuthResponse("jwt-token", 900, summary), "opaque-refresh");
        when(authService.login(any(), org.mockito.ArgumentMatchers.eq("127.0.0.1"), any())).thenReturn(session);

        mockMvc.perform(post("/api/v1/auth/login")
                .header("X-Forwarded-For", "203.0.113.99")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "email": "asha@example.com",
                      "password": "StrongPassword!123"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").value("jwt-token"));
    }
}
