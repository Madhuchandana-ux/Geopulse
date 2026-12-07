package com.geopulse.admin.dto;

import com.geopulse.provider.entity.VerificationStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateProviderVerificationRequest(
    @NotNull VerificationStatus status,
    @Size(max = 500) String reason
) {}
