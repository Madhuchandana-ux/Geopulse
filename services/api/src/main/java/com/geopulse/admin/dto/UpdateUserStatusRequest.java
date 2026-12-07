package com.geopulse.admin.dto;

import com.geopulse.identity.entity.UserStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateUserStatusRequest(@NotNull UserStatus status) {}
