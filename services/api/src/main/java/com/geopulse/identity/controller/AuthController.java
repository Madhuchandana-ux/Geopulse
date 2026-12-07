package com.geopulse.identity.controller;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.security.AuthenticatedUser;
import com.geopulse.identity.dto.AuthResponse;
import com.geopulse.identity.dto.LoginRequest;
import com.geopulse.identity.dto.RegisterRequest;
import com.geopulse.identity.dto.UserSummaryDto;
import com.geopulse.identity.service.AuthService;
import com.geopulse.identity.service.AuthService.IssuedSession;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String REFRESH_COOKIE_NAME = "geopulse_refresh_token";

    private final AuthService authService;
    private final GeoPulseProperties properties;

    public AuthController(AuthService authService, GeoPulseProperties properties) {
        this.authService = authService;
        this.properties = properties;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(
        @Valid @RequestBody RegisterRequest request,
        HttpServletRequest httpRequest,
        HttpServletResponse httpResponse
    ) {
        IssuedSession session = authService.register(
            request,
            extractClientIp(httpRequest),
            httpRequest.getHeader(HttpHeaders.USER_AGENT)
        );
        writeRefreshCookie(httpResponse, session.rawRefreshToken(), properties.security().jwt().refreshTokenTtlSeconds());
        return ResponseEntity.status(HttpStatus.CREATED).body(session.response());
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
        @Valid @RequestBody LoginRequest request,
        HttpServletRequest httpRequest,
        HttpServletResponse httpResponse
    ) {
        IssuedSession session = authService.login(
            request,
            extractClientIp(httpRequest),
            httpRequest.getHeader(HttpHeaders.USER_AGENT)
        );
        writeRefreshCookie(httpResponse, session.rawRefreshToken(), properties.security().jwt().refreshTokenTtlSeconds());
        return ResponseEntity.ok(session.response());
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        verifyAllowedOriginIfBrowserPresent(httpRequest);
        String rawRefreshToken = extractRefreshCookie(httpRequest);
        IssuedSession session = authService.refresh(
            rawRefreshToken,
            extractClientIp(httpRequest),
            httpRequest.getHeader(HttpHeaders.USER_AGENT)
        );
        writeRefreshCookie(httpResponse, session.rawRefreshToken(), properties.security().jwt().refreshTokenTtlSeconds());
        return ResponseEntity.ok(session.response());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        verifyAllowedOriginIfBrowserPresent(httpRequest);
        String rawRefreshToken = extractRefreshCookie(httpRequest);
        authService.logout(rawRefreshToken);
        writeRefreshCookie(httpResponse, "", 0);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public ResponseEntity<UserSummaryDto> me(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(authService.getCurrentUser(user.userId()));
    }

    private void writeRefreshCookie(HttpServletResponse response, String value, long maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE_NAME, value)
            .httpOnly(true)
            .secure(properties.security().cookie().secure())
            .sameSite(properties.security().cookie().sameSite())
            .path("/api/v1/auth")
            .maxAge(maxAgeSeconds)
            .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String extractRefreshCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (REFRESH_COOKIE_NAME.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /**
     * CSRF protection for cookie-backed refresh and logout endpoints:
     * if a browser sends Origin or Referer, ensure it matches the configured CORS allowlist.
     */
    private void verifyAllowedOriginIfBrowserPresent(HttpServletRequest request) {
        List<String> allowedOrigins = properties.cors().allowedOrigins();
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !origin.isBlank()) {
            if (!allowedOrigins.contains(origin)) {
                throw new ForbiddenException("CSRF_ORIGIN_MISMATCH", "Origin is not allowed.");
            }
            return;
        }
        String referer = request.getHeader(HttpHeaders.REFERER);
        if (referer != null && !referer.isBlank()) {
            try {
                URI uri = URI.create(referer);
                if (uri.getScheme() == null || uri.getAuthority() == null) {
                    throw new ForbiddenException("CSRF_REFERER_INVALID", "Invalid Referer header.");
                }
                String refererOrigin = uri.getScheme() + "://" + uri.getAuthority();
                if (!allowedOrigins.contains(refererOrigin)) {
                    throw new ForbiddenException("CSRF_REFERER_MISMATCH", "Referer origin is not allowed.");
                }
            } catch (IllegalArgumentException ex) {
                throw new ForbiddenException("CSRF_REFERER_INVALID", "Invalid Referer header.");
            }
        }
    }

    private String extractClientIp(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
