package com.memoryengine.features.user.controller;

import com.memoryengine.features.user.dto.UserProfileDtos.ChangePasswordRequest;
import com.memoryengine.features.user.dto.UserProfileDtos.UpdateProfileRequest;
import com.memoryengine.features.user.dto.UserProfileDtos.UserProfileDto;
import com.memoryengine.features.user.service.UserProfileService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping({"/api/v1/profile", "/api/profile"})
public class UserProfileController {

    private final UserProfileService profileService;

    public UserProfileController(UserProfileService profileService) {
        this.profileService = profileService;
    }

    @GetMapping
    public ResponseEntity<UserProfileDto> getProfile(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(profileService.getProfile(userId));
    }

    @PutMapping
    public ResponseEntity<UserProfileDto> updateProfile(
            Authentication authentication,
            @RequestBody UpdateProfileRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        return ResponseEntity.ok(profileService.updateProfile(userId, body));
    }

    @PostMapping("/password")
    public ResponseEntity<Void> changePassword(
            Authentication authentication,
            @RequestBody ChangePasswordRequest body
    ) {
        UUID userId = UUID.fromString(authentication.getName());
        profileService.changePassword(userId, body);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sessions/revoke")
    public ResponseEntity<Map<String, Long>> revokeSessions(Authentication authentication) {
        UUID userId = UUID.fromString(authentication.getName());
        long count = profileService.revokeActiveSessions(userId);
        return ResponseEntity.ok(Map.of("revokedCount", count));
    }
}
