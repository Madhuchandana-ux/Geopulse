package com.geopulse.identity.bootstrap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.geopulse.admin.entity.AdminAuditLogEntity;
import com.geopulse.admin.repository.AdminAuditLogRepository;
import com.geopulse.booking.entity.BookingEntity;
import com.geopulse.booking.repository.BookingRepository;
import com.geopulse.booking.repository.BookingStatusHistoryRepository;
import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.repository.UserRepository;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class DemoDataSeederTest {

    @Mock
    private Environment environment;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private ServiceCategoryRepository categoryRepository;
    @Mock
    private ProviderProfileRepository providerProfileRepository;
    @Mock
    private ProviderServiceRepository providerServiceRepository;
    @Mock
    private ProviderHotGeoCache hotGeoCache;
    @Mock
    private BookingRepository bookingRepository;
    @Mock
    private BookingStatusHistoryRepository historyRepository;
    @Mock
    private NotificationRepository notificationRepository;
    @Mock
    private AdminAuditLogRepository adminAuditLogRepository;

    private DemoDataSeeder seeder;

    @BeforeEach
    void setUp() {
        seeder = new DemoDataSeeder(
            environment,
            new DemoDataSeeder.DemoProperties("LocalDemoPass!2026"),
            userRepository,
            passwordEncoder,
            categoryRepository,
            providerProfileRepository,
            providerServiceRepository,
            hotGeoCache,
            bookingRepository,
            historyRepository,
            notificationRepository,
            adminAuditLogRepository
        );
    }

    @Test
    void runShouldSkipWhenProdProfileActive() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);

        seeder.run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void runShouldSkipWhenDemoPasswordMissing() {
        DemoDataSeeder withoutPass = new DemoDataSeeder(
            environment,
            new DemoDataSeeder.DemoProperties(""),
            userRepository,
            passwordEncoder,
            categoryRepository,
            providerProfileRepository,
            providerServiceRepository,
            hotGeoCache,
            bookingRepository,
            historyRepository,
            notificationRepository,
            adminAuditLogRepository
        );
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);

        withoutPass.run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void runShouldSeedFreshDemoEntitiesAndSyncHotGeoCache() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("encoded-hash");
        when(userRepository.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
        when(userRepository.save(any(UserEntity.class))).thenAnswer(inv -> {
            UserEntity u = inv.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });

        List<ServiceCategoryEntity> seededCats = List.of(
            category("plumbing"),
            category("electrical"),
            category("hvac-repair"),
            category("roadside-assistance"),
            category("appliance-repair"),
            category("locksmith")
        );
        for (ServiceCategoryEntity cat : seededCats) {
            when(categoryRepository.findBySlugIgnoreCase(cat.getSlug())).thenReturn(Optional.of(cat));
        }
        when(categoryRepository.findAllByOrderByNameAsc()).thenReturn(seededCats);

        when(providerProfileRepository.findByUserId(any())).thenReturn(Optional.empty());
        when(providerProfileRepository.save(any(ProviderProfileEntity.class))).thenAnswer(inv -> {
            ProviderProfileEntity p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(UUID.randomUUID());
            }
            return p;
        });
        when(providerServiceRepository.save(any(ProviderServiceEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(providerServiceRepository.findAllByProviderId(any())).thenReturn(List.of());
        when(providerServiceRepository.findAllByProviderIdAndActiveTrue(any())).thenReturn(List.of());

        when(bookingRepository.findByReferenceCode(anyString())).thenReturn(Optional.empty());
        when(bookingRepository.save(any(BookingEntity.class))).thenAnswer(inv -> {
            BookingEntity b = inv.getArgument(0);
            b.setId(UUID.randomUUID());
            return b;
        });
        when(notificationRepository.existsByUserIdAndBookingIdAndType(any(), any(), anyString())).thenReturn(false);
        when(adminAuditLogRepository.existsByActionAndTargetId(anyString(), any())).thenReturn(false);

        seeder.run(new DefaultApplicationArguments());

        verify(userRepository, times(7)).save(any(UserEntity.class));
        verify(bookingRepository, times(3)).save(any(BookingEntity.class));
        verify(hotGeoCache, times(3)).updateHotLocation(any(), anyList(), anyDouble(), anyDouble(), anyString(), any());
        verify(adminAuditLogRepository, times(1)).save(any(AdminAuditLogEntity.class));
        verify(notificationRepository, times(3)).save(any(NotificationEntity.class));
    }

    @Test
    void runShouldNotDuplicateExistingUsersOrBookingsOnRepeatRun() {
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);

        UserEntity admin = existingUser(UserRole.ADMIN, DemoDataSeeder.DEMO_ADMIN_EMAIL);
        UserEntity customer = existingUser(UserRole.CUSTOMER, DemoDataSeeder.DEMO_CUSTOMER_EMAIL);
        when(userRepository.findByEmailIgnoreCase(anyString())).thenAnswer(inv -> {
            String email = inv.getArgument(0);
            if (DemoDataSeeder.DEMO_ADMIN_EMAIL.equals(email)) {
                return Optional.of(admin);
            }
            if (DemoDataSeeder.DEMO_CUSTOMER_EMAIL.equals(email)) {
                return Optional.of(customer);
            }
            return Optional.of(existingUser(UserRole.PROVIDER, email));
        });

        List<ServiceCategoryEntity> seededCats = List.of(
            category("plumbing"),
            category("electrical"),
            category("hvac-repair"),
            category("roadside-assistance"),
            category("appliance-repair"),
            category("locksmith")
        );
        for (ServiceCategoryEntity cat : seededCats) {
            when(categoryRepository.findBySlugIgnoreCase(cat.getSlug())).thenReturn(Optional.of(cat));
        }
        when(categoryRepository.findAllByOrderByNameAsc()).thenReturn(seededCats);

        ProviderProfileEntity offlineExisting = new ProviderProfileEntity();
        offlineExisting.setId(UUID.randomUUID());
        offlineExisting.setUserId(UUID.randomUUID());
        offlineExisting.setVerificationStatus(VerificationStatus.VERIFIED);
        offlineExisting.setAvailabilityStatus(AvailabilityStatus.OFFLINE);
        when(providerProfileRepository.findByUserId(any())).thenReturn(Optional.of(offlineExisting));

        ProviderServiceEntity existingOffer = new ProviderServiceEntity();
        existingOffer.setCategoryId(seededCats.get(0).getId());
        existingOffer.setActive(true);
        when(providerServiceRepository.findAllByProviderId(any())).thenReturn(List.of(existingOffer));

        BookingEntity existingBooking = new BookingEntity();
        existingBooking.setId(UUID.randomUUID());
        when(bookingRepository.findByReferenceCode(anyString())).thenReturn(Optional.of(existingBooking));
        when(notificationRepository.existsByUserIdAndBookingIdAndType(any(), any(), anyString())).thenReturn(true);
        when(adminAuditLogRepository.existsByActionAndTargetId(anyString(), any())).thenReturn(true);

        seeder.run(new DefaultApplicationArguments());

        verify(userRepository, never()).save(any());
        verify(bookingRepository, never()).save(any());
        verify(historyRepository, never()).save(any());
        verify(notificationRepository, never()).save(any());
        verify(adminAuditLogRepository, never()).save(any());
        verify(hotGeoCache, never()).updateHotLocation(any(), anyList(), anyDouble(), anyDouble(), anyString(), any());
    }

    private static ServiceCategoryEntity category(String slug) {
        ServiceCategoryEntity cat = new ServiceCategoryEntity();
        cat.setId(UUID.randomUUID());
        cat.setSlug(slug);
        cat.setName(slug);
        cat.setActive(true);
        return cat;
    }

    private static UserEntity existingUser(UserRole role, String email) {
        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setRole(role);
        return user;
    }
}
