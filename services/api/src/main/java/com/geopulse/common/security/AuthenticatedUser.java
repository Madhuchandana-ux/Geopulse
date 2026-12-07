package com.geopulse.common.security;

import com.geopulse.identity.entity.UserRole;
import java.security.Principal;
import java.util.UUID;

public record AuthenticatedUser(
    UUID userId,
    String email,
    UserRole role
) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }
}
