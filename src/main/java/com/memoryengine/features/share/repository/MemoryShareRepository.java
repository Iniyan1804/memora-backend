package com.memoryengine.features.share.repository;

import com.memoryengine.features.share.model.MemoryShare;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MemoryShareRepository extends JpaRepository<MemoryShare, UUID> {

    List<MemoryShare> findByRecipientIdOrderByUpdatedAtDesc(UUID recipientId);

    List<MemoryShare> findByOwnerIdOrderByCreatedAtDesc(UUID ownerId);

    Optional<MemoryShare> findByShareToken(String shareToken);

    Optional<MemoryShare> findByOwnerIdAndRecipientIdAndResourceTypeAndResourceIdAndStatusIn(
            UUID ownerId,
            UUID recipientId,
            String resourceType,
            UUID resourceId,
            List<String> statuses
    );
}
