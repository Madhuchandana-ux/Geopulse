package com.geopulse.admin.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.geopulse.admin.dto.AdminAnalyticsOverviewDto;
import com.geopulse.admin.dto.AdminStatsDto;
import com.geopulse.admin.dto.OutboxEventDto;
import com.geopulse.admin.service.AdminService;
import com.geopulse.booking.service.BookingService;
import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.exception.GlobalExceptionHandler;
import com.geopulse.common.outbox.OutboxEventStatus;
import com.geopulse.common.security.JwtAuthenticationFilter;
import com.geopulse.common.security.JwtService;
import com.geopulse.common.security.SecurityConfig;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.dto.ServiceCategoryDto;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.VerificationStatus;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

@WebMvcTest(controllers = AdminController.class)
@Import({
    SecurityConfig.class,
    JwtAuthenticationFilter.class,
    JwtService.class,
    GlobalExceptionHandler.class,
    AdminControllerWebMvcTest.TestConfig.class
})
class AdminControllerWebMvcTest {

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
    private AdminService adminService;

    @MockitoBean
    private BookingService bookingService;

    @MockitoBean
    private Tracer tracer;

    @Test
    void statsShouldAllowAdminAndRejectCustomer() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        String adminJwt = jwtService.generateAccessToken(adminId, "admin@example.com", UserRole.ADMIN);
        String customerJwt = jwtService.generateAccessToken(customerId, "asha@example.com", UserRole.CUSTOMER);

        when(adminService.stats()).thenReturn(new AdminStatsDto(4, 2, 1, 1, 1, 0, 3));

        mockMvc.perform(get("/api/v1/admin/stats")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.pendingProviders").value(1));

        mockMvc.perform(get("/api/v1/admin/stats")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt))
            .andExpect(status().isForbidden());
    }

    @Test
    void verificationPatchShouldUpdateProvider() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        String adminJwt = jwtService.generateAccessToken(adminId, "admin@example.com", UserRole.ADMIN);
        ProviderProfileResponse response = new ProviderProfileResponse(
            providerId,
            UUID.randomUUID(),
            "QuickFix",
            null,
            VerificationStatus.VERIFIED,
            AvailabilityStatus.OFFLINE,
            BigDecimal.TEN,
            null,
            null,
            null,
            null,
            BigDecimal.ZERO,
            0,
            List.of(),
            Instant.now()
        );
        when(adminService.updateProviderVerification(any(), eq(providerId), eq(VerificationStatus.VERIFIED), any()))
            .thenReturn(response);

        mockMvc.perform(patch("/api/v1/admin/providers/" + providerId + "/verification")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"status":"VERIFIED"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.verificationStatus").value("VERIFIED"));
    }

    @Test
    void categoryAnalyticsAndOutboxEndpointsShouldWorkForAdmin() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String adminJwt = jwtService.generateAccessToken(adminId, "admin@example.com", UserRole.ADMIN);

        when(adminService.createCategory(any(), any())).thenReturn(
            new ServiceCategoryDto(categoryId, "carpentry", "Carpentry", "Woodwork", new BigDecimal("55.00"), "USD", true)
        );
        when(adminService.analyticsOverview()).thenReturn(
            new AdminAnalyticsOverviewDto(5, 3, 1, 1, 0, 1, 1, 2, Map.of("COMPLETED", 1L), 50.0, 0.0, 0, 1)
        );
        when(adminService.listFailedOutboxEvents(0, 20)).thenReturn(
            new PageResponse<>(
                List.of(new OutboxEventDto(
                    eventId,
                    "BOOKING",
                    UUID.randomUUID(),
                    "BOOKING_CREATED",
                    "geopulse.booking.events",
                    "pk",
                    OutboxEventStatus.FAILED,
                    5,
                    Instant.now(),
                    "broker down",
                    null,
                    Instant.now()
                )),
                0,
                20,
                1,
                1
            )
        );
        when(adminService.retryOutboxEvent(any(), eq(eventId))).thenReturn(
            new OutboxEventDto(
                eventId,
                "BOOKING",
                UUID.randomUUID(),
                "BOOKING_CREATED",
                "geopulse.booking.events",
                "pk",
                OutboxEventStatus.PENDING,
                0,
                Instant.now(),
                null,
                null,
                Instant.now()
            )
        );

        mockMvc.perform(post("/api/v1/admin/categories")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"slug":"carpentry","name":"Carpentry","basePriceHint":55.00,"currency":"USD"}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.slug").value("carpentry"));

        mockMvc.perform(get("/api/v1/admin/analytics/overview")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.completionRatePercent").value(50.0));

        mockMvc.perform(get("/api/v1/admin/outbox/failed")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].status").value("FAILED"));

        mockMvc.perform(post("/api/v1/admin/outbox/" + eventId + "/retry")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING"));
    }
}
