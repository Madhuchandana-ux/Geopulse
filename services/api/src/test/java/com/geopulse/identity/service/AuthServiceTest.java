package com.geopulse.identity.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.common.config.GeoPulseProperties;
import com.geopulse.common.exception.ConflictException;
import com.geopulse.common.exception.ForbiddenException;
import com.geopulse.common.exception.UnauthorizedException;
import com.geopulse.common.security.JwtService;
import com.geopulse.common.security.RateLimiterService;
import com.geopulse.identity.dto.LoginRequest;
import com.geopulse.identity.dto.RegisterRequest;
import com.geopulse.identity.entity.RefreshTokenEntity;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.mapper.IdentityMapper;
import com.geopulse.identity.repository.RefreshTokenRepository;
import com.geopulse.identity.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private RefreshTokenRepository refreshTokenRepository;
    @Mock
    private RateLimiterService rateLimiterService;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private AuthService authService;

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
        passwordEncoder = new BCryptPasswordEncoder(4);
        jwtService = new JwtService(props);
        authService = new AuthService(
            userRepository,
            refreshTokenRepository,
            passwordEncoder,
            jwtService,
            new IdentityMapper(),
            props,
            rateLimiterService
        );

        lenient().when(userRepository.save(any(UserEntity.class))).thenAnswer(inv -> {
            UserEntity u = inv.getArgument(0);
            if (u.getId() == null) {
                u.setId(UUID.randomUUID());
            }
            return u;
        });
        lenient().when(refreshTokenRepository.save(any(RefreshTokenEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void registerShouldNormalizeEmailHashPasswordAndIssueTokens() {
        var req = new RegisterRequest("  Asha@Example.COM ", "StrongPass!123", "Asha Verma", "+919876543210", UserRole.CUSTOMER);
        when(userRepository.existsByEmailIgnoreCase("asha@example.com")).thenReturn(false);

        AuthService.IssuedSession session = authService.register(req, "127.0.0.1", "JUnit");

        ArgumentCaptor<UserEntity> userCaptor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userRepository).save(userCaptor.capture());
        UserEntity saved = userCaptor.getValue();
        assertThat(saved.getEmail()).isEqualTo("asha@example.com");
        assertThat(saved.getPasswordHash()).isNotEqualTo("StrongPass!123");
        assertThat(passwordEncoder.matches("StrongPass!123", saved.getPasswordHash())).isTrue();

        assertThat(session.response().accessToken()).isNotBlank();
        assertThat(session.rawRefreshToken()).isNotBlank();
    }

    @Test
    void registerShouldRejectAdminSelfRegistration() {
        var req = new RegisterRequest("admin@example.com", "StrongPass!123", "Admin", null, UserRole.ADMIN);

        assertThatThrownBy(() -> authService.register(req, "127.0.0.1", "JUnit"))
            .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void registerShouldRejectDuplicateEmail() {
        var req = new RegisterRequest("asha@example.com", "StrongPass!123", "Asha", null, UserRole.CUSTOMER);
        when(userRepository.existsByEmailIgnoreCase("asha@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(req, "127.0.0.1", "JUnit"))
            .isInstanceOf(ConflictException.class);
    }

    @Test
    void loginShouldRejectSuspendedUser() {
        UserEntity user = activeUser(UserRole.CUSTOMER);
        user.setStatus(UserStatus.SUSPENDED);
        when(userRepository.findByEmailIgnoreCase("asha@example.com")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("asha@example.com", "StrongPass!123"), "127.0.0.1", "JUnit"))
            .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void refreshShouldRotateTokenAndLinkSuccessor() {
        UserEntity user = activeUser(UserRole.PROVIDER);
        String rawToken = "raw-refresh-token-1";
        UUID familyId = UUID.randomUUID();
        RefreshTokenEntity existing = new RefreshTokenEntity();
        existing.setId(UUID.randomUUID());
        existing.setUserId(user.getId());
        existing.setFamilyId(familyId);
        existing.setTokenHash(TokenHashUtil.sha256Hex(rawToken));
        existing.setExpiresAt(Instant.now().plusSeconds(3600));

        when(refreshTokenRepository.findByTokenHash(TokenHashUtil.sha256Hex(rawToken))).thenReturn(Optional.of(existing));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));

        AuthService.IssuedSession rotated = authService.refresh(rawToken, "127.0.0.1", "JUnit");

        assertThat(rotated.rawRefreshToken()).isNotEqualTo(rawToken);
        assertThat(existing.getRevokedAt()).isNotNull();
        assertThat(existing.getReplacedByTokenId()).isNotNull();
    }

    @Test
    void refreshShouldRevokeEntireFamilyWhenReuseDetected() {
        String reusedRaw = "reused-token";
        UUID familyId = UUID.randomUUID();
        RefreshTokenEntity revoked = new RefreshTokenEntity();
        revoked.setId(UUID.randomUUID());
        revoked.setUserId(UUID.randomUUID());
        revoked.setFamilyId(familyId);
        revoked.setTokenHash(TokenHashUtil.sha256Hex(reusedRaw));
        revoked.setRevokedAt(Instant.now().minusSeconds(60));
        revoked.setExpiresAt(Instant.now().plusSeconds(3600));

        when(refreshTokenRepository.findByTokenHash(TokenHashUtil.sha256Hex(reusedRaw))).thenReturn(Optional.of(revoked));

        assertThatThrownBy(() -> authService.refresh(reusedRaw, "127.0.0.1", "JUnit"))
            .isInstanceOf(UnauthorizedException.class);

        verify(refreshTokenRepository).revokeFamily(eq(familyId), any(Instant.class));
    }

    private UserEntity activeUser(UserRole role) {
        UserEntity u = new UserEntity();
        u.setId(UUID.randomUUID());
        u.setEmail("asha@example.com");
        u.setFullName("Asha Verma");
        u.setPasswordHash(passwordEncoder.encode("StrongPass!123"));
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        return u;
    }
}
