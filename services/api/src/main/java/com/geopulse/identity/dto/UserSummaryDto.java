package com.geopulse.identity.dto;

import com.geopulse.identity.entity.UserRole;
import com.geopulse.identity.entity.UserStatus;
import java.time.Instant;
import java.util.UUID;

public record UserSummaryDto(
    UUID id,
    String email,
    String fullName,
    String phoneNumber,
    UserRole role,
    UserStatus status,
    Instant createdAt
) {}
