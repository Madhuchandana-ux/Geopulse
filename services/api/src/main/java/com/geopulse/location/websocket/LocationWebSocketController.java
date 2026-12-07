package com.geopulse.location.websocket;

import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.location.dto.UpdateLocationRequest;
import com.geopulse.location.service.LocationTrackingService;
import jakarta.validation.Valid;
import java.security.Principal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * STOMP message handler for provider live location ingestion and session disconnect lifecycle logging.
 */
@Controller
public class LocationWebSocketController {

    private static final Logger log = LoggerFactory.getLogger(LocationWebSocketController.class);

    private final LocationTrackingService locationTrackingService;

    public LocationWebSocketController(LocationTrackingService locationTrackingService) {
        this.locationTrackingService = locationTrackingService;
    }

    @MessageMapping({"/provider.location", "/providers/me/location"})
    public void receiveProviderLocation(
        @Valid @Payload UpdateLocationRequest payload,
        Principal principal
    ) {
        if (!(principal instanceof UsernamePasswordAuthenticationToken auth)
            || !(auth.getPrincipal() instanceof AuthenticatedUser user)
            || user.role() != UserRole.PROVIDER) {
            throw new AccessDeniedException("Authenticated provider session required.");
        }
        locationTrackingService.updateProviderLocation(user.userId(), payload);
    }

    @EventListener
    public void handleSessionDisconnect(SessionDisconnectEvent event) {
        String sessionId = event.getSessionId();
        Principal user = event.getUser();
        log.debug(
            "WebSocket STOMP session disconnected sessionId={} user={} status={}",
            sessionId,
            user != null ? user.getName() : "anonymous",
            event.getCloseStatus()
        );
    }
}
