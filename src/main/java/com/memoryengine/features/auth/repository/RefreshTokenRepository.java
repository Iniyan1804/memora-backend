package com.memoryengine.features.auth.repository;

import com.memoryengine.features.auth.model.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHashAndRevokedFalse(String tokenHash);

    long countByUserIdAndRevokedFalseAndExpiresAtAfter(UUID userId, Instant now);

    List<RefreshToken> findByUserIdAndRevokedFalse(UUID userId);
}
