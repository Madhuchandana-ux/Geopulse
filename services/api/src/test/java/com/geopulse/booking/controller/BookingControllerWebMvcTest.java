package com.geopulse.booking.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.geopulse.booking.dto.BookingResponse;
import com.geopulse.booking.dto.BookingStatusHistoryDto;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.service.BookingService;
import com.geopulse.booking.service.BookingService.IdempotentBookingResult;
import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.dto.PageResponse;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.GlobalExceptionHandler;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.common.security.JwtAuthenticationFilter;
import com.geopulse.common.security.JwtService;
import com.geopulse.common.security.SecurityConfig;
import com.geopulse.identity.entity.UserRole;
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

@WebMvcTest(controllers = BookingController.class)
@Import({
    SecurityConfig.class,
    JwtAuthenticationFilter.class,
    JwtService.class,
    GlobalExceptionHandler.class,
    BookingControllerWebMvcTest.TestConfig.class
})
class BookingControllerWebMvcTest {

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
    private BookingService bookingService;

    @MockitoBean
    private Tracer tracer;

    @Test
    void endpointsShouldRequireAuthentication() throws Exception {
        UUID bookingId = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/bookings"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/bookings/{bookingId}", bookingId))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(post("/api/v1/bookings"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void createBookingShouldReturnCreatedAndRequireCustomerRoleAndIdempotencyKey() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);
        String providerJwt = jwtService.generateAccessToken(UUID.randomUUID(), "pro@example.com", UserRole.PROVIDER);

        when(bookingService.createBooking(eq(customerId), eq("idem-key-123"), eq("/api/v1/bookings"), any()))
            .thenReturn(new IdempotentBookingResult(sampleBooking(bookingId, customerId, providerId, categoryId, BookingStatus.REQUESTED), 201));

        String validBody = """
            {
              "providerId": "%s",
              "categoryId": "%s",
              "serviceAddress": "12 MG Road, Bengaluru",
              "serviceLatitude": 12.9716,
              "serviceLongitude": 77.5946,
              "customerNotes": "Main breaker tripping"
            }
            """.formatted(providerId, categoryId);

        mockMvc.perform(post("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .header("Idempotency-Key", "idem-key-123")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(bookingId.toString()))
            .andExpect(jsonPath("$.status").value("REQUESTED"))
            .andExpect(jsonPath("$.quotedAmount").value(350.00));

        // Provider role cannot create booking
        mockMvc.perform(post("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .header("Idempotency-Key", "idem-key-123")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // Missing Idempotency-Key header -> 400
        mockMvc.perform(post("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"));

        // Invalid payload -> 400 VALIDATION_FAILED
        mockMvc.perform(post("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .header("Idempotency-Key", "idem-key-bad")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "providerId": "%s",
                      "serviceAddress": "ab",
                      "serviceLatitude": 95.0,
                      "serviceLongitude": 77.5946
                    }
                    """.formatted(providerId)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.violations").isArray());
    }

    @Test
    void createBookingShouldReturnConflictOnIdempotencyMismatch() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);

        when(bookingService.createBooking(eq(customerId), eq("idem-dup"), eq("/api/v1/bookings"), any()))
            .thenThrow(new ConflictException("IDEMPOTENCY_KEY_CONFLICT", "Idempotency-Key was already used with a different booking payload."));

        mockMvc.perform(post("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .header("Idempotency-Key", "idem-dup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "providerId": "%s",
                      "categoryId": "%s",
                      "serviceAddress": "12 MG Road, Bengaluru",
                      "serviceLatitude": 12.9716,
                      "serviceLongitude": 77.5946
                    }
                    """.formatted(providerId, categoryId)))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_KEY_CONFLICT"));
    }

    @Test
    void providerAcceptRejectProgressAndIncomingShouldEnforceRoleAndConflicts() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID providerUserId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();

        String providerJwt = jwtService.generateAccessToken(providerUserId, "pro@example.com", UserRole.PROVIDER);
        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);

        BookingResponse incoming = sampleBooking(bookingId, customerId, providerId, categoryId, BookingStatus.REQUESTED);
        when(bookingService.listBookings(any(AuthenticatedUser.class), eq(BookingStatus.REQUESTED), eq(0), eq(20)))
            .thenReturn(new PageResponse<>(List.of(incoming), 0, 20, 1, 1));
        when(bookingService.acceptBooking(providerUserId, bookingId))
            .thenReturn(sampleBooking(bookingId, customerId, providerId, categoryId, BookingStatus.ACCEPTED));
        when(bookingService.rejectBooking(providerUserId, bookingId, "Busy"))
            .thenReturn(sampleBooking(bookingId, customerId, providerId, categoryId, BookingStatus.REJECTED));
        when(bookingService.updateProgress(providerUserId, bookingId, BookingStatus.IN_PROGRESS, "Started"))
            .thenReturn(sampleBooking(bookingId, customerId, providerId, categoryId, BookingStatus.IN_PROGRESS));

        mockMvc.perform(get("/api/v1/bookings/incoming")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].status").value("REQUESTED"));

        mockMvc.perform(get("/api/v1/bookings/incoming")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/bookings/{bookingId}/accept", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(post("/api/v1/bookings/{bookingId}/accept", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/bookings/{bookingId}/reject", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "reason": "Busy" }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("REJECTED"));

        mockMvc.perform(patch("/api/v1/bookings/{bookingId}/status", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "status": "IN_PROGRESS", "reason": "Started" }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        when(bookingService.updateProgress(providerUserId, bookingId, BookingStatus.COMPLETED, null))
            .thenThrow(new ConflictException("BOOKING_STATE_CONFLICT", "Booking cannot transition from REQUESTED to COMPLETED."));

        mockMvc.perform(patch("/api/v1/bookings/{bookingId}/status", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + providerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "status": "COMPLETED" }
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("BOOKING_STATE_CONFLICT"));
    }

    @Test
    void listGetHistoryCancelShouldHandleOwnershipMissingRecordsAndAdmin() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID otherCustomerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();

        String customerJwt = jwtService.generateAccessToken(customerId, "cust@example.com", UserRole.CUSTOMER);
        String otherJwt = jwtService.generateAccessToken(otherCustomerId, "other@example.com", UserRole.CUSTOMER);
        String adminJwt = jwtService.generateAccessToken(adminId, "admin@example.com", UserRole.ADMIN);

        BookingResponse booking = sampleBooking(bookingId, customerId, providerId, categoryId, BookingStatus.REQUESTED);
        when(bookingService.listBookings(any(AuthenticatedUser.class), eq(BookingStatus.REQUESTED), eq(0), eq(20)))
            .thenReturn(new PageResponse<>(List.of(booking), 0, 20, 1, 1));
        when(bookingService.getBooking(eq(new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER)), eq(bookingId)))
            .thenReturn(booking);
        when(bookingService.getBooking(eq(new AuthenticatedUser(adminId, "admin@example.com", UserRole.ADMIN)), eq(bookingId)))
            .thenReturn(booking);
        when(bookingService.getBooking(eq(new AuthenticatedUser(otherCustomerId, "other@example.com", UserRole.CUSTOMER)), eq(bookingId)))
            .thenThrow(new ForbiddenException("BOOKING_ACCESS_DENIED", "You do not have permission to access this booking."));
        when(bookingService.getBooking(any(), eq(missingId)))
            .thenThrow(new ResourceNotFoundException("BOOKING_NOT_FOUND", "Booking not found."));

        when(bookingService.getBookingHistory(any(), eq(bookingId)))
            .thenReturn(List.of(new BookingStatusHistoryDto(
                UUID.randomUUID(),
                bookingId,
                null,
                BookingStatus.REQUESTED,
                customerId,
                "Booking created",
                Instant.now()
            )));

        when(bookingService.cancelBooking(any(), eq(bookingId), eq("No longer needed")))
            .thenReturn(sampleBooking(bookingId, customerId, providerId, categoryId, BookingStatus.CANCELLED));

        mockMvc.perform(get("/api/v1/bookings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .param("status", "PENDING"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(bookingId.toString()));

        mockMvc.perform(get("/api/v1/bookings/{bookingId}", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(bookingId.toString()));

        mockMvc.perform(get("/api/v1/bookings/{bookingId}", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherJwt))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("BOOKING_ACCESS_DENIED"));

        mockMvc.perform(get("/api/v1/bookings/{bookingId}", missingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("BOOKING_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/bookings/{bookingId}/history", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].toStatus").value("REQUESTED"));

        mockMvc.perform(post("/api/v1/bookings/{bookingId}/cancel", bookingId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    { "reason": "No longer needed" }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    private static BookingResponse sampleBooking(
        UUID bookingId,
        UUID customerId,
        UUID providerId,
        UUID categoryId,
        BookingStatus status
    ) {
        return new BookingResponse(
            bookingId,
            "GP-20261207-TEST01",
            customerId,
            providerId,
            "QuickFix Electricals",
            categoryId,
            "Electrical",
            status,
            "12 MG Road, Bengaluru",
            12.9716,
            77.5946,
            "tdr1y9t",
            "Main breaker tripping",
            new BigDecimal("350.00"),
            "INR",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            0L,
            Instant.now(),
            Instant.now()
        );
    }
}
