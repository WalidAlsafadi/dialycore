package org.dialycore.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/identity")
class IdentityController {
    private final StaffSessions sessions;

    IdentityController(StaffSessions sessions) {
        this.sessions = sessions;
    }

    @PostMapping("/login")
    StaffSessions.Tokens login(@Valid @RequestBody Login body) {
        return sessions.login(body.username(), body.password(), body.deviceLabel().strip())
                .orElseThrow(IdentityController::invalidCredentials);
    }

    @PostMapping("/refresh")
    StaffSessions.Tokens refresh(@Valid @RequestBody Refresh body) {
        return sessions.refresh(body.refreshToken()).orElseThrow(IdentityController::invalidCredentials);
    }

    @GetMapping("/me")
    StaffSessions.Profile profile(@AuthenticationPrincipal Jwt access) {
        return sessions.current(access);
    }

    @PostMapping("/password")
    StaffSessions.Tokens password(@AuthenticationPrincipal Jwt access, @Valid @RequestBody PasswordChange body) {
        return sessions.changePassword(access, body.currentPassword(), body.newPassword(), body.deviceLabel().strip());
    }

    @GetMapping("/sessions")
    List<IdentityRepository.Device> devices(@AuthenticationPrincipal Jwt access) {
        return sessions.devices(access);
    }

    @PostMapping("/sessions/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal Jwt access, @PathVariable UUID id) {
        sessions.revoke(access, id);
    }

    private static ResponseStatusException invalidCredentials() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
    }

    record Login(@NotBlank @Size(max = 80) String username,
                 @NotBlank @Size(max = 72) String password,
                 @NotBlank @Size(max = 80) String deviceLabel) {}
    record PasswordChange(@NotBlank @Size(max = 72) String currentPassword,
                          @NotBlank @Size(max = 72) String newPassword,
                          @NotBlank @Size(max = 80) String deviceLabel) {}
    record Refresh(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String refreshToken) {}
}
