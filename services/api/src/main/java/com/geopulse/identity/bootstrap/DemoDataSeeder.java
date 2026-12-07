package com.geopulse.identity.bootstrap;

import com.geopulse.admin.entity.AdminAuditLogEntity;
import com.geopulse.admin.repository.AdminAuditLogRepository;
import com.geopulse.booking.entity.BookingEntity;
import com.geopulse.booking.entity.BookingStatus;
import com.geopulse.booking.entity.BookingStatusHistoryEntity;
import com.geopulse.booking.repository.BookingRepository;
import com.geopulse.booking.repository.BookingStatusHistoryRepository;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import com.geopulse.identity.repository.UserRepository;
import com.geopulse.location.geo.GeohashUtil;
import com.geopulse.notification.entity.NotificationEntity;
import com.geopulse.notification.repository.NotificationRepository;
import com.geopulse.provider.entity.AvailabilityStatus;
import com.geopulse.provider.entity.ProviderProfileEntity;
import com.geopulse.provider.entity.ProviderServiceEntity;
import com.geopulse.provider.entity.ServiceCategoryEntity;
import com.geopulse.provider.entity.VerificationStatus;
import com.geopulse.provider.repository.ProviderProfileRepository;
import com.geopulse.provider.repository.ProviderServiceRepository;
import com.geopulse.provider.repository.ServiceCategoryRepository;
import com.geopulse.provider.service.ProviderHotGeoCache;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent local interview-demo dataset seeder.
 * Active only when the "demo" profile is enabled and never executes under "prod".
 */
@Component
@Profile("demo & !prod")
@Order(20)
@EnableConfigurationProperties(DemoDataSeeder.DemoProperties.class)
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    public static final String DEMO_ADMIN_EMAIL = "admin@geopulse.local";
    public static final String DEMO_CUSTOMER_EMAIL = "customer.demo@geopulse.local";
    public static final String DEMO_PROVIDER_ONLINE_1_EMAIL = "provider.online1@geopulse.local";
    public static final String DEMO_PROVIDER_ONLINE_2_EMAIL = "provider.online2@geopulse.local";
    public static final String DEMO_PROVIDER_ONLINE_3_EMAIL = "provider.online3@geopulse.local";
    public static final String DEMO_PROVIDER_OFFLINE_EMAIL = "provider.offline@geopulse.local";
    public static final String DEMO_PROVIDER_PENDING_EMAIL = "provider.pending@geopulse.local";

    private final Environment environment;
    private final DemoProperties demoProperties;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final ServiceCategoryRepository categoryRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final ProviderServiceRepository providerServiceRepository;
    private final ProviderHotGeoCache hotGeoCache;
    private final BookingRepository bookingRepository;
    private final BookingStatusHistoryRepository historyRepository;
    private final NotificationRepository notificationRepository;
    private final AdminAuditLogRepository adminAuditLogRepository;

    public DemoDataSeeder(
        Environment environment,
        DemoProperties demoProperties,
        UserRepository userRepository,
        PasswordEncoder passwordEncoder,
        ServiceCategoryRepository categoryRepository,
        ProviderProfileRepository providerProfileRepository,
        ProviderServiceRepository providerServiceRepository,
        ProviderHotGeoCache hotGeoCache,
        BookingRepository bookingRepository,
        BookingStatusHistoryRepository historyRepository,
        NotificationRepository notificationRepository,
        AdminAuditLogRepository adminAuditLogRepository
    ) {
        this.environment = environment;
        this.demoProperties = demoProperties;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.categoryRepository = categoryRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.providerServiceRepository = providerServiceRepository;
        this.hotGeoCache = hotGeoCache;
        this.bookingRepository = bookingRepository;
        this.historyRepository = historyRepository;
        this.notificationRepository = notificationRepository;
        this.adminAuditLogRepository = adminAuditLogRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            log.warn("Refusing to seed demo data when prod profile is active.");
            return;
        }

        String rawPassword = demoProperties.password() == null ? "" : demoProperties.password();
        if (rawPassword.length() < 12) {
            log.warn("GEOPULSE_DEMO_PASSWORD is unset or shorter than 12 chars; skipping local demo seeding.");
            return;
        }

        Instant now = Instant.now();

        UserEntity admin = ensureAdminUser(rawPassword);
        UserEntity customer = ensureUser(DEMO_CUSTOMER_EMAIL, "Asha Verma", "+919876540100", UserRole.CUSTOMER, rawPassword);

        Map<String, ServiceCategoryEntity> categories = ensureCategories();
        ServiceCategoryEntity plumbing = categories.get("plumbing");
        ServiceCategoryEntity electrical = categories.get("electrical");
        ServiceCategoryEntity hvac = categories.get("hvac-repair");
        ServiceCategoryEntity roadside = categories.get("roadside-assistance");
        ServiceCategoryEntity appliance = categories.get("appliance-repair");
        ServiceCategoryEntity locksmith = categories.get("locksmith");

        UserEntity p1User = ensureUser(
            DEMO_PROVIDER_ONLINE_1_EMAIL, "Vikram Rao", "+919876540201", UserRole.PROVIDER, rawPassword
        );
        ProviderProfileEntity p1 = ensureProviderProfile(
            p1User,
            "Bengaluru Rapid Plumbing & Electrical",
            "Verified 24/7 rapid response specialist near MG Road and Shivajinagar.",
            VerificationStatus.VERIFIED,
            AvailabilityStatus.ONLINE,
            12.9716,
            77.5946,
            new BigDecimal("12.00"),
            new BigDecimal("4.90"),
            42,
            now,
            List.of(
                new OfferSpec(plumbing, new BigDecimal("48.00")),
                new OfferSpec(electrical, new BigDecimal("55.00"))
            )
        );

        UserEntity p2User = ensureUser(
            DEMO_PROVIDER_ONLINE_2_EMAIL, "Meera Nair", "+919876540202", UserRole.PROVIDER, rawPassword
        );
        ProviderProfileEntity p2 = ensureProviderProfile(
            p2User,
            "Indiranagar Precision HVAC & Appliances",
            "Split AC diagnostics, cooling repairs, and kitchen appliance servicing across East Bengaluru.",
            VerificationStatus.VERIFIED,
            AvailabilityStatus.ONLINE,
            12.9784,
            77.6408,
            new BigDecimal("15.00"),
            new BigDecimal("4.80"),
            29,
            now,
            List.of(
                new OfferSpec(hvac, new BigDecimal("65.00")),
                new OfferSpec(appliance, new BigDecimal("60.00")),
                new OfferSpec(plumbing, new BigDecimal("52.00"))
            )
        );

        UserEntity p3User = ensureUser(
            DEMO_PROVIDER_ONLINE_3_EMAIL, "Karthik Shetty", "+919876540203", UserRole.PROVIDER, rawPassword
        );
        ProviderProfileEntity p3 = ensureProviderProfile(
            p3User,
            "Koramangala Swift Roadside & Locksmith",
            "Mobile battery jump-starts, smart lock rekeying, and emergency electrical dispatch.",
            VerificationStatus.VERIFIED,
            AvailabilityStatus.ONLINE,
            12.9352,
            77.6245,
            new BigDecimal("15.00"),
            new BigDecimal("4.75"),
            34,
            now,
            List.of(
                new OfferSpec(roadside, new BigDecimal("55.00")),
                new OfferSpec(locksmith, new BigDecimal("50.00")),
                new OfferSpec(electrical, new BigDecimal("58.00"))
            )
        );

        UserEntity pOfflineUser = ensureUser(
            DEMO_PROVIDER_OFFLINE_EMAIL, "Suresh Kulkarni", "+919876540204", UserRole.PROVIDER, rawPassword
        );
        ensureProviderProfile(
            pOfflineUser,
            "Jayanagar After-Hours Plumbing",
            "Off-shift residential plumbing contractor (excluded while OFFLINE).",
            VerificationStatus.VERIFIED,
            AvailabilityStatus.OFFLINE,
            12.9308,
            77.5838,
            new BigDecimal("10.00"),
            new BigDecimal("4.60"),
            18,
            now,
            List.of(new OfferSpec(plumbing, new BigDecimal("42.00")))
        );

        UserEntity pPendingUser = ensureUser(
            DEMO_PROVIDER_PENDING_EMAIL, "Divya Menon", "+919876540205", UserRole.PROVIDER, rawPassword
        );
        ensureProviderProfile(
            pPendingUser,
            "HSR Metro Electrical & HVAC",
            "Newly onboarded contractor awaiting admin credential review.",
            VerificationStatus.PENDING,
            AvailabilityStatus.OFFLINE,
            null,
            null,
            new BigDecimal("10.00"),
            BigDecimal.ZERO,
            0,
            now,
            List.of(
                new OfferSpec(electrical, new BigDecimal("50.00")),
                new OfferSpec(hvac, new BigDecimal("65.00"))
            )
        );

        BookingEntity completedBooking = ensureBooking(
            "GP-DEMO-0001",
            customer.getId(),
            p1.getId(),
            plumbing.getId(),
            BookingStatus.COMPLETED,
            "18 Church Street, Shanthala Nagar, Bengaluru",
            12.9746,
            77.6046,
            "Kitchen sink valve leak resolved during prior visit.",
            new BigDecimal("48.00"),
            now.minus(1, ChronoUnit.DAYS),
            now.minus(23, ChronoUnit.HOURS),
            now.minus(22, ChronoUnit.HOURS),
            customer.getId(),
            p1User.getId()
        );
        ensureNotification(
            customer.getId(),
            completedBooking.getId(),
            "BOOKING_COMPLETED",
            "Service Completed",
            "Your provider marked GP-DEMO-0001 as completed."
        );

        BookingEntity enRouteBooking = ensureBooking(
            "GP-DEMO-0002",
            customer.getId(),
            p3.getId(),
            electrical.getId(),
            BookingStatus.PROVIDER_EN_ROUTE,
            "42 Residency Road, Ashok Nagar, Bengaluru",
            12.9682,
            77.6012,
            "Living room breaker panel tripping under AC load.",
            new BigDecimal("58.00"),
            now.minus(20, ChronoUnit.MINUTES),
            null,
            null,
            customer.getId(),
            p3User.getId()
        );
        ensureNotification(
            customer.getId(),
            enRouteBooking.getId(),
            "BOOKING_PROVIDER_EN_ROUTE",
            "Provider En Route",
            "Your provider is on the way for GP-DEMO-0002."
        );

        BookingEntity requestedBooking = ensureBooking(
            "GP-DEMO-0003",
            customer.getId(),
            p2.getId(),
            hvac.getId(),
            BookingStatus.REQUESTED,
            "105 100 Feet Road, Indiranagar, Bengaluru",
            12.9765,
            77.6382,
            "Split AC indoor unit cooling inspection requested.",
            new BigDecimal("65.00"),
            null,
            null,
            null,
            customer.getId(),
            p2User.getId()
        );
        ensureNotification(
            p2User.getId(),
            requestedBooking.getId(),
            "BOOKING_CREATED",
            "New Booking Request",
            "You have a new booking request GP-DEMO-0003."
        );

        BookingEntity inProgressBooking = ensureBooking(
            "GP-DEMO-0004",
            customer.getId(),
            p2.getId(),
            appliance.getId(),
            BookingStatus.IN_PROGRESS,
            "77 12th Main Road, HAL 2nd Stage, Indiranagar, Bengaluru",
            12.9719,
            77.6412,
            "Refrigerator compressor relay replacement in progress.",
            new BigDecimal("60.00"),
            now.minus(50, ChronoUnit.MINUTES),
            now.minus(15, ChronoUnit.MINUTES),
            null,
            customer.getId(),
            p2User.getId()
        );
        ensureNotification(
            customer.getId(),
            inProgressBooking.getId(),
            "BOOKING_IN_PROGRESS",
            "Service Started",
            "Work has started for GP-DEMO-0004."
        );

        ensureAuditLog(
            admin.getId(),
            "PROVIDER_VERIFICATION_UPDATED",
            "PROVIDER",
            p1.getId(),
            "{\"status\":\"VERIFIED\",\"reason\":\"Local interview demo baseline\"}"
        );

        log.info("Local interview demo data initialized/verified (customer={}, onlineProviders=3, pendingProviders=1).",
            DEMO_CUSTOMER_EMAIL);
    }

    private UserEntity ensureAdminUser(String rawPassword) {
        return userRepository.findByEmailIgnoreCase(DEMO_ADMIN_EMAIL)
            .orElseGet(() -> userRepository.findAll().stream()
                .filter(u -> u.getRole() == UserRole.ADMIN)
                .findFirst()
                .orElseGet(() -> ensureUser(DEMO_ADMIN_EMAIL, "GeoPulse Demo Admin", null, UserRole.ADMIN, rawPassword))
            );
    }

    private UserEntity ensureUser(
        String email,
        String fullName,
        String phoneNumber,
        UserRole role,
        String rawPassword
    ) {
        return userRepository.findByEmailIgnoreCase(email).orElseGet(() -> {
            UserEntity user = new UserEntity();
            user.setEmail(email);
            user.setPasswordHash(passwordEncoder.encode(rawPassword));
            user.setFullName(fullName);
            user.setPhoneNumber(phoneNumber);
            user.setRole(role);
            user.setStatus(UserStatus.ACTIVE);
            return userRepository.save(user);
        });
    }

    private Map<String, ServiceCategoryEntity> ensureCategories() {
        List<CategorySeed> defaults = List.of(
            new CategorySeed("plumbing", "Plumbing", "Leak repairs, pipe fitting, drain clearing, and bathroom fixtures.", "45.00"),
            new CategorySeed("electrical", "Electrical", "Circuit breaker diagnostics, wiring, outlet and lighting installation.", "50.00"),
            new CategorySeed("hvac-repair", "HVAC & Cooling", "Air conditioning servicing, thermostat troubleshooting, and ventilation.", "65.00"),
            new CategorySeed("roadside-assistance", "Roadside Assistance", "Jump starts, tire changes, emergency lockout, and mobile diagnostics.", "55.00"),
            new CategorySeed("appliance-repair", "Appliance Repair", "Washer, refrigerator, oven, and home appliance maintenance.", "60.00"),
            new CategorySeed("locksmith", "Locksmith", "Residential lock replacement, rekeying, and emergency entry.", "50.00")
        );

        for (CategorySeed seed : defaults) {
            categoryRepository.findBySlugIgnoreCase(seed.slug()).orElseGet(() -> {
                ServiceCategoryEntity cat = new ServiceCategoryEntity();
                cat.setSlug(seed.slug());
                cat.setName(seed.name());
                cat.setDescription(seed.description());
                cat.setBasePriceHint(new BigDecimal(seed.basePriceHint()));
                cat.setCurrency("USD");
                cat.setActive(true);
                return categoryRepository.save(cat);
            });
        }

        return categoryRepository.findAllByOrderByNameAsc().stream()
            .collect(Collectors.toMap(ServiceCategoryEntity::getSlug, c -> c, (a, b) -> a));
    }

    private ProviderProfileEntity ensureProviderProfile(
        UserEntity providerUser,
        String displayName,
        String bio,
        VerificationStatus verificationStatus,
        AvailabilityStatus availabilityStatus,
        Double latitude,
        Double longitude,
        BigDecimal radiusKm,
        BigDecimal ratingAvg,
        int ratingCount,
        Instant now,
        List<OfferSpec> offers
    ) {
        ProviderProfileEntity profile = providerProfileRepository.findByUserId(providerUser.getId())
            .orElseGet(() -> {
                ProviderProfileEntity entity = new ProviderProfileEntity();
                entity.setUserId(providerUser.getId());
                entity.setDisplayName(displayName);
                entity.setBio(bio);
                entity.setVerificationStatus(verificationStatus);
                entity.setAvailabilityStatus(availabilityStatus);
                entity.setServiceRadiusKm(radiusKm);
                entity.setRatingAvg(ratingAvg);
                entity.setRatingCount(ratingCount);
                if (latitude != null && longitude != null) {
                    entity.setActiveLatitude(latitude);
                    entity.setActiveLongitude(longitude);
                    entity.setActiveGeohash(GeohashUtil.encode(latitude, longitude, 7));
                    entity.setLocationUpdatedAt(now);
                }
                return providerProfileRepository.save(entity);
            });

        List<ProviderServiceEntity> existingServices = providerServiceRepository.findAllByProviderId(profile.getId());
        if (existingServices.isEmpty()) {
            for (OfferSpec offer : offers) {
                ProviderServiceEntity ps = new ProviderServiceEntity();
                ps.setProviderId(profile.getId());
                ps.setCategoryId(offer.category().getId());
                ps.setBaseRate(offer.baseRate());
                ps.setCurrency("USD");
                ps.setActive(true);
                providerServiceRepository.save(ps);
            }
            existingServices = providerServiceRepository.findAllByProviderIdAndActiveTrue(profile.getId());
        }

        if (profile.getVerificationStatus() == VerificationStatus.VERIFIED
            && profile.getAvailabilityStatus() == AvailabilityStatus.ONLINE
            && profile.getActiveLatitude() != null
            && profile.getActiveLongitude() != null) {
            profile.setLocationUpdatedAt(now);
            String geohash7 = profile.getActiveGeohash() != null
                ? profile.getActiveGeohash()
                : GeohashUtil.encode(profile.getActiveLatitude(), profile.getActiveLongitude(), 7);
            profile.setActiveGeohash(geohash7);
            providerProfileRepository.save(profile);

            List<UUID> categoryIds = existingServices.stream()
                .filter(ProviderServiceEntity::isActive)
                .map(ProviderServiceEntity::getCategoryId)
                .toList();
            hotGeoCache.updateHotLocation(
                profile.getId(),
                categoryIds,
                profile.getActiveLatitude(),
                profile.getActiveLongitude(),
                geohash7,
                now
            );
        }

        return profile;
    }

    private BookingEntity ensureBooking(
        String referenceCode,
        UUID customerId,
        UUID providerId,
        UUID categoryId,
        BookingStatus status,
        String serviceAddress,
        double latitude,
        double longitude,
        String notes,
        BigDecimal quotedAmount,
        Instant acceptedAt,
        Instant startedAt,
        Instant completedAt,
        UUID customerActorId,
        UUID providerActorId
    ) {
        return bookingRepository.findByReferenceCode(referenceCode).orElseGet(() -> {
            BookingEntity booking = new BookingEntity();
            booking.setReferenceCode(referenceCode);
            booking.setCustomerId(customerId);
            booking.setProviderId(providerId);
            booking.setCategoryId(categoryId);
            booking.setStatus(status);
            booking.setServiceAddress(serviceAddress);
            booking.setServiceLatitude(latitude);
            booking.setServiceLongitude(longitude);
            booking.setServiceGeohash(GeohashUtil.encode(latitude, longitude, 7));
            booking.setCustomerNotes(notes);
            booking.setQuotedAmount(quotedAmount);
            booking.setCurrency("USD");
            booking.setAcceptedAt(acceptedAt);
            booking.setStartedAt(startedAt);
            booking.setCompletedAt(completedAt);
            BookingEntity saved = bookingRepository.save(booking);

            recordHistory(saved.getId(), null, BookingStatus.REQUESTED, customerActorId, "Demo booking created");
            if (status == BookingStatus.ACCEPTED
                || status == BookingStatus.PROVIDER_EN_ROUTE
                || status == BookingStatus.IN_PROGRESS
                || status == BookingStatus.COMPLETED) {
                recordHistory(saved.getId(), BookingStatus.REQUESTED, BookingStatus.ACCEPTED, providerActorId, "Demo provider accepted");
            }
            if (status == BookingStatus.PROVIDER_EN_ROUTE
                || status == BookingStatus.IN_PROGRESS
                || status == BookingStatus.COMPLETED) {
                recordHistory(saved.getId(), BookingStatus.ACCEPTED, BookingStatus.PROVIDER_EN_ROUTE, providerActorId, "Provider heading to job location");
            }
            if (status == BookingStatus.IN_PROGRESS || status == BookingStatus.COMPLETED) {
                recordHistory(saved.getId(), BookingStatus.PROVIDER_EN_ROUTE, BookingStatus.IN_PROGRESS, providerActorId, "Work in progress");
            }
            if (status == BookingStatus.COMPLETED) {
                recordHistory(saved.getId(), BookingStatus.IN_PROGRESS, BookingStatus.COMPLETED, providerActorId, "Work completed");
            }
            return saved;
        });
    }

    private void recordHistory(UUID bookingId, BookingStatus fromStatus, BookingStatus toStatus, UUID actorId, String reason) {
        BookingStatusHistoryEntity history = new BookingStatusHistoryEntity();
        history.setBookingId(bookingId);
        history.setFromStatus(fromStatus);
        history.setToStatus(toStatus);
        history.setChangedByUserId(actorId);
        history.setReason(reason);
        historyRepository.save(history);
    }

    private void ensureNotification(UUID userId, UUID bookingId, String type, String title, String body) {
        if (notificationRepository.existsByUserIdAndBookingIdAndType(userId, bookingId, type)) {
            return;
        }
        NotificationEntity entity = new NotificationEntity();
        entity.setUserId(userId);
        entity.setBookingId(bookingId);
        entity.setType(type);
        entity.setTitle(title);
        entity.setBody(body);
        notificationRepository.save(entity);
    }

    private void ensureAuditLog(UUID actorUserId, String action, String targetType, UUID targetId, String details) {
        if (adminAuditLogRepository.existsByActionAndTargetId(action, targetId)) {
            return;
        }
        AdminAuditLogEntity entry = new AdminAuditLogEntity();
        entry.setActorUserId(actorUserId);
        entry.setAction(action);
        entry.setTargetType(targetType);
        entry.setTargetId(targetId);
        entry.setDetails(details);
        adminAuditLogRepository.save(entry);
    }

    private record CategorySeed(String slug, String name, String description, String basePriceHint) {}

    private record OfferSpec(ServiceCategoryEntity category, BigDecimal baseRate) {}

    @ConfigurationProperties(prefix = "geopulse.demo")
    public record DemoProperties(String password) {}
}
