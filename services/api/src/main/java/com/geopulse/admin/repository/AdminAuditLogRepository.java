package com.geopulse.admin.repository;

import com.geopulse.admin.entity.AdminAuditLogEntity;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AdminAuditLogRepository extends JpaRepository<AdminAuditLogEntity, UUID> {}
