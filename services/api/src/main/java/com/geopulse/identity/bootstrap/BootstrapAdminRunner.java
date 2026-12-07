package com.geopulse.identity.bootstrap;

import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@EnableConfigurationProperties(BootstrapAdminRunner.BootstrapAdminProperties.class)
public class BootstrapAdminRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminRunner.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final BootstrapAdminProperties properties;

    public BootstrapAdminRunner(
        UserRepository userRepository,
        PasswordEncoder passwordEncoder,
        BootstrapAdminProperties properties
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String email = properties.adminEmail() == null ? "" : properties.adminEmail().trim();
        String password = properties.adminPassword() == null ? "" : properties.adminPassword();
        if (email.isBlank() || password.isBlank()) {
            return;
        }
        if (userRepository.existsByRole(UserRole.ADMIN)) {
            return;
        }
        if (password.length() < 12) {
            log.warn("BOOTSTRAP_ADMIN_PASSWORD is too short; skipping admin bootstrap.");
            return;
        }
        UserEntity admin = new UserEntity();
        admin.setEmail(email.toLowerCase());
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setFullName(properties.adminFullName() == null || properties.adminFullName().isBlank()
            ? "GeoPulse Admin"
            : properties.adminFullName().trim());
        admin.setRole(UserRole.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);
        userRepository.save(admin);
        log.info("Bootstrapped local administrator account for email={}", email.toLowerCase());
    }

    @ConfigurationProperties(prefix = "geopulse.bootstrap")
    public record BootstrapAdminProperties(String adminEmail, String adminPassword, String adminFullName) {}
}
