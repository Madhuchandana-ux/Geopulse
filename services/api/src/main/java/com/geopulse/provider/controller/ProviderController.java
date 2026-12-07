package com.geopulse.provider.controller;

import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.location.dto.LocationUpdateResponse;
import com.geopulse.location.dto.UpdateLocationRequest;
import com.geopulse.location.service.LocationTrackingService;
import com.geopulse.provider.dto.CreateProviderProfileRequest;
import com.geopulse.provider.dto.NearbySearchResponse;
import com.geopulse.provider.dto.ProviderProfileResponse;
import com.geopulse.provider.dto.UpdateAvailabilityRequest;
import com.geopulse.provider.dto.UpdateProviderProfileRequest;
import com.geopulse.provider.service.ProviderDiscoveryService;
import com.geopulse.provider.service.ProviderService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for provider profile management and nearby-provider discovery.
 */
@RestController
@RequestMapping("/api/v1/providers")
public class ProviderController {

    private final ProviderService providerService;
    private final ProviderDiscoveryService providerDiscoveryService;
    private final LocationTrackingService locationTrackingService;

    public ProviderController(
        ProviderService providerService,
        ProviderDiscoveryService providerDiscoveryService,
        LocationTrackingService locationTrackingService
    ) {
        this.providerService = providerService;
        this.providerDiscoveryService = providerDiscoveryService;
        this.locationTrackingService = locationTrackingService;
    }

    @GetMapping("/nearby")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    public ResponseEntity<NearbySearchResponse> findNearbyProviders(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestParam double lat,
        @RequestParam double lng,
        @RequestParam(required = false) Double radiusKm,
        @RequestParam UUID categoryId,
        @RequestParam(required = false) Integer limit
    ) {
        return ResponseEntity.ok(
            providerDiscoveryService.findNearby(user.userId(), lat, lng, radiusKm, categoryId, limit)
        );
    }

    @GetMapping("/{providerId}")
    public ResponseEntity<ProviderProfileResponse> getPublicProfile(@PathVariable UUID providerId) {
        return ResponseEntity.ok(providerService.getPublicProfile(providerId));
    }

    @PostMapping("/profile")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<ProviderProfileResponse> createProfile(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody CreateProviderProfileRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(providerService.createProfile(user.userId(), request));
    }

    @GetMapping("/me/profile")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<ProviderProfileResponse> getMyProfile(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(providerService.getMyProfile(user.userId()));
    }

    @PutMapping("/me/profile")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<ProviderProfileResponse> updateMyProfile(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody UpdateProviderProfileRequest request
    ) {
        return ResponseEntity.ok(providerService.updateMyProfile(user.userId(), request));
    }

    @PatchMapping("/me/availability")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<ProviderProfileResponse> updateAvailability(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody UpdateAvailabilityRequest request
    ) {
        return ResponseEntity.ok(providerService.updateAvailability(user.userId(), request));
    }

    @PutMapping("/me/location")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<LocationUpdateResponse> updateMyLocation(
        @AuthenticationPrincipal AuthenticatedUser user,
        @Valid @RequestBody UpdateLocationRequest request
    ) {
        return ResponseEntity.ok(locationTrackingService.updateProviderLocation(user.userId(), request));
    }
}
