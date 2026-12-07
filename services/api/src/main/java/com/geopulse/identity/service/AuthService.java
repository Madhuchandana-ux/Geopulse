package com.geopulse.identity.service;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.ResourceNotFoundException;
import com.geopulse.common.exception.UnauthorizedException;
import com.geopulse.common.security.JwtService;
import com.geopulse.common.security.RateLimiterService;
import com.geopulse.identity.dto.AuthResponse;
import com.geopulse.identity.dto.LoginRequest;
import com.geopulse.identity.dto.RegisterRequest;
import com.geopulse.identity.dto.UserSummaryDto;
import com.geopulse.identity.entity.RefreshTokenEntity;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.mapper.IdentityMapper;
import com.geopulse.identity.repository.RefreshTokenRepository;
import com.geopulse.identity.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    public record IssuedSession(AuthResponse response, String rawRefreshToken) {}

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final IdentityMapper identityMapper;
    private final GeoPulseProperties properties;
    private final RateLimiterService rateLimiterService;

    public AuthService(
        UserRepository userRepository,
        RefreshTokenRepository refreshTokenRepository,
        PasswordEncoder passwordEncoder,
        JwtService jwtService,
        IdentityMapper identityMapper,
        GeoPulseProperties properties,
        RateLimiterService rateLimiterService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.identityMapper = identityMapper;
        this.properties = properties;
        this.rateLimiterService = rateLimiterService;
    }

    @Transactional
    public IssuedSession register(RegisterRequest request, String clientIp, String userAgent) {
        rateLimiterService.checkLimit("auth-register", clientIp, 10, Duration.ofMinutes(1));

        if (request.role() == UserRole.ADMIN) {
            throw new ForbiddenException("ADMIN_REGISTRATION_FORBIDDEN", "Admin accounts cannot be self-registered.");
        }

        String normalizedEmail = normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("EMAIL_ALREADY_EXISTS", "An account with this email already exists.");
        }

        UserEntity user = new UserEntity();
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setFullName(request.fullName().trim());
        user.setPhoneNumber(request.phoneNumber() == null ? null : request.phoneNumber().trim());
        user.setRole(request.role());
        user.setStatus(UserStatus.ACTIVE);
        userRepository.save(user);

        return issueNewSession(user, UUID.randomUUID(), UUID.randomUUID(), clientIp, userAgent);
    }

    @Transactional
    public IssuedSession login(LoginRequest request, String clientIp, String userAgent) {
        String normalizedEmail = normalizeEmail(request.email());
        rateLimiterService.checkLimit("auth-login", clientIp + ":" + normalizedEmail, 15, Duration.ofMinutes(1));

        UserEntity user = userRepository.findByEmailIgnoreCase(normalizedEmail)
            .orElseThrow(() -> new UnauthorizedException("INVALID_CREDENTIALS", "Invalid email or password."));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("INVALID_CREDENTIALS", "Invalid email or password.");
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ForbiddenException("ACCOUNT_NOT_ACTIVE", "Your account is currently " + user.getStatus() + ".");
        }

        return issueNewSession(user, UUID.randomUUID(), UUID.randomUUID(), clientIp, userAgent);
    }

    /**
     * Rotates the refresh token and revokes the entire token family if reuse of a revoked token is detected.
     */
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public IssuedSession refresh(String rawRefreshToken, String clientIp, String userAgent) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new UnauthorizedException("REFRESH_TOKEN_MISSING", "Refresh token is required.");
        }

        String hash = TokenHashUtil.sha256Hex(rawRefreshToken);
        RefreshTokenEntity existing = refreshTokenRepository.findByTokenHash(hash)
            .orElseThrow(() -> new UnauthorizedException("INVALID_REFRESH_TOKEN", "Refresh token is invalid."));

        Instant now = Instant.now();
        if (existing.isRevoked()) {
            log.warn("Refresh token reuse detected for familyId={} userId={}", existing.getFamilyId(), existing.getUserId());
            refreshTokenRepository.revokeFamily(existing.getFamilyId(), now);
            throw new UnauthorizedException("REFRESH_TOKEN_REUSED", "Session revoked due to suspicious token reuse.");
        }

        if (existing.isExpired(now)) {
            existing.setRevokedAt(now);
            refreshTokenRepository.save(existing);
            throw new UnauthorizedException("REFRESH_TOKEN_EXPIRED", "Refresh token has expired.");
        }

        UserEntity user = userRepository.findById(existing.getUserId())
            .orElseThrow(() -> new UnauthorizedException("USER_NOT_FOUND", "User account no longer exists."));

        if (user.getStatus() != UserStatus.ACTIVE) {
            refreshTokenRepository.revokeFamily(existing.getFamilyId(), now);
            throw new ForbiddenException("ACCOUNT_NOT_ACTIVE", "Account is not active.");
        }

        UUID successorId = UUID.randomUUID();
        IssuedSession nextSession = issueNewSession(user, existing.getFamilyId(), successorId, clientIp, userAgent);
        existing.setRevokedAt(now);
        existing.setReplacedByTokenId(successorId);
        refreshTokenRepository.save(existing);
        return nextSession;
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String hash = TokenHashUtil.sha256Hex(rawRefreshToken);
        refreshTokenRepository.findByTokenHash(hash).ifPresent(token ->
            refreshTokenRepository.revokeFamily(token.getFamilyId(), Instant.now())
        );
    }

    @Transactional(readOnly = true)
    public UserSummaryDto getCurrentUser(UUID userId) {
        UserEntity user = userRepository.findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "User not found."));
        return identityMapper.toSummary(user);
    }

    private IssuedSession issueNewSession(
        UserEntity user,
        UUID familyId,
        UUID tokenId,
        String clientIp,
        String userAgent
    ) {
        String rawRefresh = TokenHashUtil.generateOpaqueToken();
        RefreshTokenEntity refreshEntity = new RefreshTokenEntity();
        refreshEntity.setId(tokenId);
        refreshEntity.setUserId(user.getId());
        refreshEntity.setTokenHash(TokenHashUtil.sha256Hex(rawRefresh));
        refreshEntity.setFamilyId(familyId);
        refreshEntity.setExpiresAt(Instant.now().plusSeconds(properties.security().jwt().refreshTokenTtlSeconds()));
        refreshEntity.setIpAddress(truncate(clientIp, 45));
        refreshEntity.setUserAgent(truncate(userAgent, 255));
        refreshTokenRepository.save(refreshEntity);

        String accessToken = jwtService.generateAccessToken(user.getId(), user.getEmail(), user.getRole());
        AuthResponse response = new AuthResponse(
            accessToken,
            jwtService.getAccessTokenTtlSeconds(),
            identityMapper.toSummary(user)
        );
        return new IssuedSession(response, rawRefresh);
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
