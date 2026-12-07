package com.geopulse.provider.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.GlobalExceptionHandler;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.security.JwtAuthenticationFilter;
import com.geopulse.common.security.JwtService;
import com.geopulse.common.security.SecurityConfig;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.location.dto.LocationUpdateResponse;
import com.geopulse.location.service.LocationTrackingService;
import com.geopulse.provider.dto.NearbyProviderDto;
import com.geopulse.provider.dto.NearbySearchResponse;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.dto.ProviderServiceDto;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.service.ProviderDiscoveryService;
import com.geopulse.provider.service.ProviderService;
import io.micrometer.tracing.Tracer;
import java.math.BigDecimal;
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

@WebMvcTest(controllers = ProviderController.class)
@Import({
    SecurityConfig.class,
    JwtAuthenticationFilter.class,
    JwtService.class,
    GlobalExceptionHandler.class,
    ProviderControllerWebMvcTest.TestConfig.class
})
class ProviderControllerWebMvcTest {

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
    private ProviderService providerService;

    @MockitoBean
    private ProviderDiscoveryService providerDiscoveryService;

    @MockitoBean
    private LocationTrackingService locationTrackingService;

    @MockitoBean
    private Tracer tracer;

    @Test
    void endpointsShouldRequireAuthentication() throws Exception {
        UUID categoryId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();

        mockMvc.perform(get("/api/v1/providers/nearby")
                .param("lat", "12.9716")
                .param("lng", "77.5946")
                .param("categoryId", categoryId.toString()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/providers/{providerId}", providerId))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/providers/me/profile"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void createProfileShouldAllowProviderAndReturnCreated() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(userId, "pro@example.com", UserRole.PROVIDER);

        when(providerService.createProfile(eq(userId), any()))
            .thenReturn(sampleProfile(providerId, userId, categoryId, VerificationStatus.PENDING, AvailabilityStatus.OFFLINE));

        mockMvc.perform(post("/api/v1/providers/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "displayName": "QuickFix Electricals",
                      "bio": "Licensed residential electrician",
                      "serviceRadiusKm": 10.0,
                      "services": [
                        {
                          "categoryId": "%s",
                          "baseRate": 350.00,
                          "currency": "INR"
                        }
                      ]
                    }
                    """.formatted(categoryId)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(providerId.toString()))
            .andExpect(jsonPath("$.displayName").value("QuickFix Electricals"))
            .andExpect(jsonPath("$.verificationStatus").value("PENDING"))
            .andExpect(jsonPath("$.availabilityStatus").value("OFFLINE"));
    }

    @Test
    void createProfileShouldRejectCustomerRoleAndInvalidPayload() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);
        String providerJwt = jwtService.generateAccessToken(providerId, "pro@example.com", UserRole.PROVIDER);

        mockMvc.perform(post("/api/v1/providers/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "displayName": "QuickFix Electricals",
                      "serviceRadiusKm": 10.0,
                      "services": [
                        {
                          "categoryId": "%s",
                          "baseRate": 350.00,
                          "currency": "INR"
                        }
                      ]
                    }
                    """.formatted(categoryId)))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/providers/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "displayName": "A",
                      "serviceRadiusKm": 0.2,
                      "services": []
                    }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.violations").isArray());
    }

    @Test
    void getAndUpdateMyProfileShouldWorkForProvider() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(userId, "pro@example.com", UserRole.PROVIDER);

        ProviderProfileResponse profile = sampleProfile(
            providerId,
            userId,
            categoryId,
            VerificationStatus.VERIFIED,
            AvailabilityStatus.OFFLINE
        );
        when(providerService.getMyProfile(userId)).thenReturn(profile);
        when(providerService.updateMyProfile(eq(userId), any())).thenReturn(profile);

        mockMvc.perform(get("/api/v1/providers/me/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.userId").value(userId.toString()))
            .andExpect(jsonPath("$.verificationStatus").value("VERIFIED"));

        mockMvc.perform(put("/api/v1/providers/me/profile")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "displayName": "QuickFix Electricals",
                      "bio": "Updated bio",
                      "serviceRadiusKm": 12.0,
                      "services": [
                        {
                          "categoryId": "%s",
                          "baseRate": 400.00,
                          "currency": "INR"
                        }
                      ]
                    }
                    """.formatted(categoryId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(providerId.toString()));
    }

    @Test
    void updateAvailabilityShouldToggleOnlineAndPropagateUnverifiedForbidden() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(userId, "pro@example.com", UserRole.PROVIDER);

        when(providerService.updateAvailability(eq(userId), any()))
            .thenReturn(sampleProfile(providerId, userId, categoryId, VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE))
            .thenThrow(new ForbiddenException("PROVIDER_NOT_VERIFIED", "Only verified providers can go ONLINE."));

        mockMvc.perform(patch("/api/v1/providers/me/availability")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "availabilityStatus": "ONLINE",
                      "latitude": 12.9716,
                      "longitude": 77.5946
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.availabilityStatus").value("ONLINE"));

        mockMvc.perform(patch("/api/v1/providers/me/availability")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "availabilityStatus": "ONLINE",
                      "latitude": 12.9716,
                      "longitude": 77.5946
                    }
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("PROVIDER_NOT_VERIFIED"));
    }

    @Test
    void getPublicProfileShouldReturnProfileOrNotFoundForAuthenticatedUser() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);

        when(providerService.getPublicProfile(providerId))
            .thenReturn(sampleProfile(providerId, ownerId, categoryId, VerificationStatus.VERIFIED, AvailabilityStatus.ONLINE));

        mockMvc.perform(get("/api/v1/providers/{providerId}", providerId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(providerId.toString()))
            .andExpect(jsonPath("$.displayName").value("QuickFix Electricals"));

        UUID missingId = UUID.randomUUID();
        when(providerService.getPublicProfile(missingId))
            .thenThrow(new ResourceNotFoundException("PROVIDER_NOT_FOUND", "Provider not found."));

        mockMvc.perform(get("/api/v1/providers/{providerId}", missingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("PROVIDER_NOT_FOUND"));
    }

    @Test
    void findNearbyShouldAllowCustomerAndAdminAndRejectProviderRole() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();

        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);
        String adminJwt = jwtService.generateAccessToken(adminId, "admin@example.com", UserRole.ADMIN);
        String providerJwt = jwtService.generateAccessToken(providerUserId, "pro@example.com", UserRole.PROVIDER);

        NearbySearchResponse response = new NearbySearchResponse(
            new NearbySearchResponse.SearchCenterDto(12.9716, 77.5946, "tdr1y"),
            5.0,
            List.of(new NearbyProviderDto(
                providerId,
                "QuickFix Electricals",
                "Licensed residential electrician",
                new BigDecimal("4.85"),
                42,
                1.42,
                12.9720,
                77.5950,
                AvailabilityStatus.ONLINE,
                new NearbyProviderDto.ServiceOfferDto(categoryId, "Electrical", new BigDecimal("350.00"), "INR"),
                Instant.parse("2026-12-07T05:32:10Z")
            ))
        );

        when(providerDiscoveryService.findNearby(customerId, 12.9716, 77.5946, 5.0, categoryId, 10))
            .thenReturn(response);
        when(providerDiscoveryService.findNearby(adminId, 12.9716, 77.5946, null, categoryId, null))
            .thenReturn(response);

        mockMvc.perform(get("/api/v1/providers/nearby")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .param("lat", "12.9716")
                .param("lng", "77.5946")
                .param("radiusKm", "5.0")
                .param("categoryId", categoryId.toString())
                .param("limit", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.searchCenter.geohash").value("tdr1y"))
            .andExpect(jsonPath("$.radiusKm").value(5.0))
            .andExpect(jsonPath("$.providers[0].providerId").value(providerId.toString()))
            .andExpect(jsonPath("$.providers[0].distanceKm").value(1.42));

        verify(providerDiscoveryService).findNearby(customerId, 12.9716, 77.5946, 5.0, categoryId, 10);

        mockMvc.perform(get("/api/v1/providers/nearby")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                .param("lat", "12.9716")
                .param("lng", "77.5946")
                .param("categoryId", categoryId.toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.providers[0].displayName").value("QuickFix Electricals"));

        mockMvc.perform(get("/api/v1/providers/nearby")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .param("lat", "12.9716")
                .param("lng", "77.5946")
                .param("categoryId", categoryId.toString()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
    }

    @Test
    void findNearbyShouldReturnBadRequestForInvalidCoordinatesOrMissingParams() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);

        when(providerDiscoveryService.findNearby(customerId, 95.0, 77.5946, null, categoryId, null))
            .thenThrow(new IllegalArgumentException("Latitude must be between -90.0 and 90.0 degrees."));

        mockMvc.perform(get("/api/v1/providers/nearby")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .param("lat", "95.0")
                .param("lng", "77.5946")
                .param("categoryId", categoryId.toString()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"));

        mockMvc.perform(get("/api/v1/providers/nearby")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .param("lat", "12.9716")
                .param("lng", "77.5946"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"));
    }

    @Test
    void updateLocationShouldAllowProviderAndRejectCustomerUnauthenticatedAndInvalidPayload() throws Exception {
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        String providerJwt = jwtService.generateAccessToken(providerUserId, "pro@example.com", UserRole.PROVIDER);
        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);

        mockMvc.perform(put("/api/v1/providers/me/location")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "latitude": 12.9716, "longitude": 77.5946 }
                    """))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(put("/api/v1/providers/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "latitude": 12.9716, "longitude": 77.5946 }
                    """))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        mockMvc.perform(put("/api/v1/providers/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "latitude": 95.0, "longitude": 77.5946, "accuracy": -1.0 }
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        when(locationTrackingService.updateProviderLocation(eq(providerUserId), any()))
            .thenReturn(new LocationUpdateResponse(
                providerId,
                12.9716,
                77.5946,
                "tdr1y9t",
                Instant.parse("2026-12-07T06:00:00Z"),
                true,
                List.of(bookingId)
            ))
            .thenThrow(new ConflictException("PROVIDER_OFFLINE", "Provider must be ONLINE or BUSY to publish live location updates."))
            .thenThrow(new ForbiddenException("BOOKING_PROVIDER_MISMATCH", "Only the assigned provider can publish tracking updates for this booking."));

        mockMvc.perform(put("/api/v1/providers/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "latitude": 12.9716,
                      "longitude": 77.5946,
                      "accuracy": 12.5,
                      "recordedAt": "2026-12-07T06:00:00Z"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.providerId").value(providerId.toString()))
            .andExpect(jsonPath("$.geohash").value("tdr1y9t"))
            .andExpect(jsonPath("$.checkpointPersisted").value(true))
            .andExpect(jsonPath("$.broadcastBookingIds[0]").value(bookingId.toString()));

        mockMvc.perform(put("/api/v1/providers/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "latitude": 12.9716, "longitude": 77.5946 }
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("PROVIDER_OFFLINE"));

        mockMvc.perform(put("/api/v1/providers/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "latitude": 12.9716, "longitude": 77.5946, "bookingId": "%s" }
                    """.formatted(UUID.randomUUID())))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("BOOKING_PROVIDER_MISMATCH"));
    }

    @Test
    void updateLocationShouldReturnMethodNotAllowedForPost() throws Exception {
        UUID providerUserId = UUID.randomUUID();
        String providerJwt = jwtService.generateAccessToken(providerUserId, "pro@example.com", UserRole.PROVIDER);

        mockMvc.perform(post("/api/v1/providers/me/location")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "latitude": 12.9716, "longitude": 77.5946 }
                    """))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(jsonPath("$.errorCode").value("METHOD_NOT_ALLOWED"));
    }

    private static ProviderProfileResponse sampleProfile(
        UUID providerId,
        UUID userId,
        UUID categoryId,
        VerificationStatus verificationStatus,
        AvailabilityStatus availabilityStatus
    ) {
        return new ProviderProfileResponse(
            providerId,
            userId,
            "QuickFix Electricals",
            "Licensed residential electrician",
            verificationStatus,
            availabilityStatus,
            new BigDecimal("10.0"),
            12.9716,
            77.5946,
            "tdr1y9t",
            Instant.parse("2026-12-07T05:32:10Z"),
            new BigDecimal("4.85"),
            42,
            List.of(new ProviderServiceDto(
                UUID.randomUUID(),
                categoryId,
                "Electrical",
                new BigDecimal("350.00"),
                "INR",
                true
            )),
            Instant.parse("2026-12-07T05:00:00Z")
        );
    }
}
