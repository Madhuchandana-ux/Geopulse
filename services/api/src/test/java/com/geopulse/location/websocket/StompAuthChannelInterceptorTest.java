package com.geopulse.location.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.common.security.JwtService;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.repository.UserRepository;
import com.geopulse.location.service.LocationTrackingService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

@ExtendWith(MockitoExtension.class)
class StompAuthChannelInterceptorTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private LocationTrackingService locationTrackingService;
    @Mock
    private MessageChannel channel;

    private JwtService jwtService;
    private StompAuthChannelInterceptor interceptor;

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
        jwtService = new JwtService(props);
        interceptor = new StompAuthChannelInterceptor(jwtService, userRepository, locationTrackingService);
    }

    @Test
    void connectShouldAuthenticateValidJwtAndRejectMissingInvalidOrSuspendedUsers() {
        UUID userId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(userId, "cust@example.com", UserRole.CUSTOMER);

        UserEntity active = new UserEntity();
        active.setId(userId);
        active.setRole(UserRole.CUSTOMER);
        active.setStatus(UserStatus.ACTIVE);
        when(userRepository.findById(userId)).thenReturn(Optional.of(active));

        StompHeaderAccessor connectAccessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        connectAccessor.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        connectAccessor.setLeaveMutable(true);
        Message<?> result = interceptor.preSend(MessageBuilder.createMessage(new byte[0], connectAccessor.getMessageHeaders()), channel);

        StompHeaderAccessor outAccessor = StompHeaderAccessor.wrap(result);
        assertThat(outAccessor.getUser()).isInstanceOf(UsernamePasswordAuthenticationToken.class);

        // Missing header
        StompHeaderAccessor missingAuth = StompHeaderAccessor.create(StompCommand.CONNECT);
        assertThatThrownBy(() -> interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], missingAuth.getMessageHeaders()), channel))
            .isInstanceOf(AccessDeniedException.class);

        // Invalid token
        StompHeaderAccessor badToken = StompHeaderAccessor.create(StompCommand.CONNECT);
        badToken.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt");
        assertThatThrownBy(() -> interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], badToken.getMessageHeaders()), channel))
            .isInstanceOf(AccessDeniedException.class);

        // Suspended user
        UserEntity suspended = new UserEntity();
        suspended.setId(userId);
        suspended.setRole(UserRole.CUSTOMER);
        suspended.setStatus(UserStatus.SUSPENDED);
        when(userRepository.findById(userId)).thenReturn(Optional.of(suspended));
        StompHeaderAccessor suspendedConnect = StompHeaderAccessor.create(StompCommand.CONNECT);
        suspendedConnect.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        assertThatThrownBy(() -> interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], suspendedConnect.getMessageHeaders()), channel))
            .isInstanceOf(AccessDeniedException.class);

        // Expired JWT
        String expiredJwt = Jwts.builder()
            .subject(userId.toString())
            .claim("email", "cust@example.com")
            .claim("role", UserRole.CUSTOMER.name())
            .issuedAt(Date.from(Instant.now().minusSeconds(1200)))
            .expiration(Date.from(Instant.now().minusSeconds(60)))
            .signWith(Keys.hmacShaKeyFor("0123456789abcdef0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)))
            .compact();
        StompHeaderAccessor expiredConnect = StompHeaderAccessor.create(StompCommand.CONNECT);
        expiredConnect.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt);
        assertThatThrownBy(() -> interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], expiredConnect.getMessageHeaders()), channel))
            .isInstanceOf(AccessDeniedException.class);

        // Role mismatch between JWT and DB
        UserEntity roleChanged = new UserEntity();
        roleChanged.setId(userId);
        roleChanged.setRole(UserRole.PROVIDER);
        roleChanged.setStatus(UserStatus.ACTIVE);
        when(userRepository.findById(userId)).thenReturn(Optional.of(roleChanged));
        StompHeaderAccessor mismatchConnect = StompHeaderAccessor.create(StompCommand.CONNECT);
        mismatchConnect.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        assertThatThrownBy(() -> interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], mismatchConnect.getMessageHeaders()), channel))
            .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void connectWithMatchingActiveUserShouldSucceedAndSetPrincipal() {
        UUID userId = UUID.randomUUID();
        String jwt = jwtService.generateAccessToken(userId, "pro@example.com", UserRole.PROVIDER);
        UserEntity active = new UserEntity();
        active.setId(userId);
        active.setRole(UserRole.PROVIDER);
        active.setStatus(UserStatus.ACTIVE);
        when(userRepository.findById(userId)).thenReturn(Optional.of(active));

        StompHeaderAccessor connect = StompHeaderAccessor.create(StompCommand.CONNECT);
        connect.setNativeHeader(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        connect.setLeaveMutable(true);
        Message<?> result = interceptor.preSend(MessageBuilder.createMessage(new byte[0], connect.getMessageHeaders()), channel);
        assertThat(StompHeaderAccessor.wrap(result).getUser()).isInstanceOf(UsernamePasswordAuthenticationToken.class);
    }

    @Test
    void subscribeAndSendShouldEnforceAuthorization() {
        UUID customerId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        AuthenticatedUser customer = new AuthenticatedUser(customerId, "cust@example.com", UserRole.CUSTOMER);
        var customerAuth = new UsernamePasswordAuthenticationToken(customer, null, List.of());

        String destination = LocationTrackingService.trackingDestination(bookingId);
        StompHeaderAccessor subAccessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        subAccessor.setUser(customerAuth);
        subAccessor.setDestination(destination);
        interceptor.preSend(MessageBuilder.createMessage(new byte[0], subAccessor.getMessageHeaders()), channel);
        verify(locationTrackingService).authorizeTrackingSubscription(customer, destination);

        // Denied subscription propagates
        doThrow(new AccessDeniedException("Forbidden")).when(locationTrackingService)
            .authorizeTrackingSubscription(customer, destination);
        assertThatThrownBy(() -> interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], subAccessor.getMessageHeaders()), channel))
            .isInstanceOf(AccessDeniedException.class);

        // Customer cannot SEND to /app/provider.location
        StompHeaderAccessor sendAsCustomer = StompHeaderAccessor.create(StompCommand.SEND);
        sendAsCustomer.setUser(customerAuth);
        sendAsCustomer.setDestination("/app/provider.location");
        assertThatThrownBy(() -> interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], sendAsCustomer.getMessageHeaders()), channel))
            .isInstanceOf(AccessDeniedException.class);

        // Provider can SEND to /app/provider.location
        AuthenticatedUser provider = new AuthenticatedUser(UUID.randomUUID(), "pro@example.com", UserRole.PROVIDER);
        var providerAuth = new UsernamePasswordAuthenticationToken(provider, null, List.of());
        StompHeaderAccessor sendAsProvider = StompHeaderAccessor.create(StompCommand.SEND);
        sendAsProvider.setUser(providerAuth);
        sendAsProvider.setDestination("/app/provider.location");
        assertThat(interceptor.preSend(
            MessageBuilder.createMessage(new byte[0], sendAsProvider.getMessageHeaders()), channel)).isNotNull();
    }
}
