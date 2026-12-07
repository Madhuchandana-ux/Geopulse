package com.geopulse.identity.mapper;

import com.geopulse.identity.dto.UserSummaryDto;
import com.geopulse.identity.entity.UserEntity;
import org.springframework.stereotype.Component;

@Component
public class IdentityMapper {

    public UserSummaryDto toSummary(UserEntity entity) {
        return new UserSummaryDto(
            entity.getId(),
            entity.getEmail(),
            entity.getFullName(),
            entity.getPhoneNumber(),
            entity.getRole(),
            entity.getStatus(),
            entity.getCreatedAt()
        );
    }
}
