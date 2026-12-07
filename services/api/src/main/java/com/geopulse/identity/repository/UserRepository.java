package com.geopulse.identity.repository;

import com.geopulse.identity.entity.UserEntity;
import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {

    Optional<UserEntity> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    Page<UserEntity> findByRole(UserRole role, Pageable pageable);

    Page<UserEntity> findByStatus(UserStatus status, Pageable pageable);

    Page<UserEntity> findByRoleAndStatus(UserRole role, UserStatus status, Pageable pageable);

    boolean existsByRole(UserRole role);

    long countByRole(UserRole role);
}
