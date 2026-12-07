package com.geopulse.location.websocket;

import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.common.security.JwtService;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.repository.UserRepository;
import com.geopulse.location.service.LocationTrackingService;
import io.jsonwebtoken.JwtException;
import java.security.Principal;
import java.util.List;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Enforces JWT authentication on STOMP CONNECT and booking-level ownership authorization on SUBSCRIBE/SEND.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final LocationTrackingService locationTrackingService;

    public StompAuthChannelInterceptor(
        JwtService jwtService,
        UserRepository userRepository,
        @Lazy LocationTrackingService locationTrackingService
    ) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.locationTrackingService = locationTrackingService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        if (StompCommand.CONNECT.equals(command)) {
            handleConnect(accessor);
        } else if (StompCommand.SUBSCRIBE.equals(command)) {
            handleSubscribe(accessor);
        } else if (StompCommand.SEND.equals(command)) {
            handleSend(accessor);
        }

        return message;
    }

    private void handleConnect(StompHeaderAccessor accessor) {
        String authHeader = accessor.getFirstNativeHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            throw new AccessDeniedException("Missing Authorization Bearer token on STOMP CONNECT.");
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            throw new AccessDeniedException("Empty Authorization Bearer token on STOMP CONNECT.");
        }

        AuthenticatedUser principal;
        try {
            principal = jwtService.parseAndValidate(token);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new AccessDeniedException("Invalid JWT token on STOMP CONNECT.");
        }

        UserEntity user = userRepository.findById(principal.userId())
            .orElseThrow(() -> new AccessDeniedException("Authenticated user not found."));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new AccessDeniedException("User account is not active.");
        }
        if (user.getRole() != principal.role()) {
            throw new AccessDeniedException("Token role does not match current user role.");
        }

        var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + principal.role().name()));
        var authentication = new UsernamePasswordAuthenticationToken(principal, null, authorities);
        accessor.setUser(authentication);
    }

    private void handleSubscribe(StompHeaderAccessor accessor) {
        AuthenticatedUser actor = extractAuthenticatedUser(accessor.getUser());
        String destination = accessor.getDestination();
        if (destination == null || destination.isBlank()) {
            throw new AccessDeniedException("Subscription destination is required.");
        }

        if (destination.startsWith("/user/queue/")) {
            return;
        }

        locationTrackingService.authorizeTrackingSubscription(actor, destination);
    }

    private void handleSend(StompHeaderAccessor accessor) {
        AuthenticatedUser actor = extractAuthenticatedUser(accessor.getUser());
        String destination = accessor.getDestination();
        if (destination == null || destination.isBlank()) {
            throw new AccessDeniedException("Message destination is required.");
        }

        if ("/app/provider.location".equals(destination) || "/app/providers/me/location".equals(destination)) {
            if (actor.role() != UserRole.PROVIDER) {
                throw new AccessDeniedException("Only providers may publish live location updates.");
            }
            return;
        }

        throw new AccessDeniedException("Unsupported STOMP SEND destination: " + destination);
    }

    private AuthenticatedUser extractAuthenticatedUser(Principal userPrincipal) {
        if (userPrincipal instanceof UsernamePasswordAuthenticationToken auth
            && auth.getPrincipal() instanceof AuthenticatedUser authenticatedUser) {
            return authenticatedUser;
        }
        throw new AccessDeniedException("Authenticated STOMP session is required.");
    }
}
