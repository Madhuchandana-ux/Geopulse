package com.geopulse.notification.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.exception.GlobalExceptionHandler;
import com.geopulse.common.security.JwtAuthenticationFilter;
import com.geopulse.common.security.JwtService;
import com.geopulse.common.security.SecurityConfig;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.notification.dto.NotificationDto;
import com.geopulse.notification.service.NotificationService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = NotificationController.class)
@Import({
    SecurityConfig.class,
    JwtAuthenticationFilter.class,
    JwtService.class,
    GlobalExceptionHandler.class,
    NotificationControllerWebMvcTest.TestConfig.class
})
class NotificationControllerWebMvcTest {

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
    private NotificationService notificationService;

    @MockitoBean
    private Tracer tracer;

    @Test
    void notificationsEndpointsShouldRequireAuthAndServeUserNotifications() throws Exception {
        mockMvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());

        UUID userId = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(userId, "asha@example.com", UserRole.CUSTOMER);

        var dto = new NotificationDto(notifId, UUID.randomUUID(), "BOOKING_ACCEPTED", "Booking Accepted", "Accepted", false, null, Instant.now());
        when(notificationService.listNotifications(userId, false, 0, 20))
            .thenReturn(new PageResponse<>(List.of(dto), 0, 20, 1, 1));
        when(notificationService.unreadCount(userId)).thenReturn(1L);
        when(notificationService.markAsRead(userId, notifId))
            .thenReturn(new NotificationDto(notifId, dto.bookingId(), "BOOKING_ACCEPTED", "Booking Accepted", "Accepted", true, Instant.now(), dto.createdAt()));
        when(notificationService.markAllAsRead(userId)).thenReturn(1);

        mockMvc.perform(get("/api/v1/notifications")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].title").value("Booking Accepted"));

        mockMvc.perform(get("/api/v1/notifications/unread-count")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.unreadCount").value(1));

        mockMvc.perform(patch("/api/v1/notifications/" + notifId + "/read")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.read").value(true));

        mockMvc.perform(post("/api/v1/notifications/read-all")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.updated").value(1));
    }
}
