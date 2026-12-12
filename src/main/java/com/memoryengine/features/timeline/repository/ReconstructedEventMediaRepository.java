package com.memoryengine.features.timeline.repository;

import com.memoryengine.features.timeline.model.ReconstructedEventMedia;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ReconstructedEventMediaRepository extends JpaRepository<ReconstructedEventMedia, UUID> {

    List<ReconstructedEventMedia> findByEventIdInOrderBySortOrderAsc(Collection<UUID> eventIds);

    List<ReconstructedEventMedia> findByEventIdOrderBySortOrderAsc(UUID eventId);
}
