package com.example.platform.identity.api;

import java.util.UUID;

import com.example.platform.identity.application.IdentityDirectoryService;
import com.example.platform.identity.domain.IdentityUserStatus;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/identity/users")
public class IdentityLifecycleController {

    private final IdentityDirectoryService identityDirectoryService;

    public IdentityLifecycleController(IdentityDirectoryService identityDirectoryService) {
        this.identityDirectoryService = identityDirectoryService;
    }

    @PatchMapping("/{userId}/status")
    public ResponseEntity<IdentityStatusChangeResponse> changeStatus(
            @PathVariable UUID userId,
            @Valid @RequestBody IdentityStatusChangeRequest request) {
        identityDirectoryService.changeStatus(userId, request.newStatus(), request.reason());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new IdentityStatusChangeResponse(userId, request.newStatus()));
    }

    public record IdentityStatusChangeResponse(UUID userId, IdentityUserStatus status) {
    }
}
