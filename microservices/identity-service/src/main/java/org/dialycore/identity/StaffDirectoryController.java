package org.dialycore.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/identity")
class StaffDirectoryController {
    private final StaffDirectory directory;
    private final StaffSessions sessions;
    private final IdentityRepository repository;

    StaffDirectoryController(StaffDirectory directory, StaffSessions sessions, IdentityRepository repository) {
        this.directory = directory;
        this.sessions = sessions;
        this.repository = repository;
    }

    /** Names for the attribution shown on records. Any signed-in staff member may resolve the ids they can see. */
    @GetMapping("/staff-names")
    List<IdentityRepository.StaffName> names(@AuthenticationPrincipal Jwt access,
                                             @RequestParam("id") @Size(min = 1, max = 100) List<UUID> ids) {
        sessions.current(access);
        return repository.names(ids);
    }

    @GetMapping("/roles")
    List<StaffDirectory.Role> roles(@AuthenticationPrincipal Jwt access) {
        return directory.roleCatalog(access);
    }

    @GetMapping("/staff/{id}/security-events")
    List<StaffDirectory.SecurityEvent> events(@AuthenticationPrincipal Jwt access, @PathVariable UUID id) {
        return directory.securityEvents(access, id);
    }

    @PostMapping("/staff")
    @ResponseStatus(HttpStatus.CREATED)
    StaffDirectory.Credential create(@AuthenticationPrincipal Jwt access, @Valid @RequestBody Create body) {
        return directory.create(access, new StaffDirectory.NewAccount(body.username(), body.displayName(),
                body.jobTitle(), body.department(), body.roles()), body.reason().strip());
    }

    @PutMapping("/staff/{id}/roles")
    StaffDirectory.Member roles(@AuthenticationPrincipal Jwt access, @PathVariable UUID id,
                                @Valid @RequestBody RoleChange body) {
        return directory.setRoles(access, id, body.roles(), body.jobTitle(), body.department(), body.reason().strip());
    }

    @PostMapping("/staff/{id}/password-reset")
    StaffDirectory.Credential reset(@AuthenticationPrincipal Jwt access, @PathVariable UUID id,
                                    @Valid @RequestBody Reset body) {
        return directory.resetPassword(access, id, body.reason().strip());
    }

    @GetMapping("/staff")
    List<StaffDirectory.Member> staff(@AuthenticationPrincipal Jwt access) {
        return directory.staff(access);
    }

    @GetMapping("/permissions")
    List<String> permissions(@AuthenticationPrincipal Jwt access) {
        return directory.permissionCodes(access);
    }

    @GetMapping("/staff-changes")
    List<StaffDirectory.Change> changes(@AuthenticationPrincipal Jwt access) {
        return directory.changes(access);
    }

    @PutMapping("/staff/{id}/permissions/{permission}")
    StaffDirectory.Member permission(@AuthenticationPrincipal Jwt access, @PathVariable UUID id,
                                     @PathVariable String permission, @Valid @RequestBody PermissionChange body) {
        return directory.setPermission(access, id, permission, body.effect(), body.reason().strip());
    }

    @PutMapping("/staff/{id}/active")
    StaffDirectory.Member active(@AuthenticationPrincipal Jwt access, @PathVariable UUID id,
                                 @Valid @RequestBody ActiveChange body) {
        return directory.setActive(access, id, body.active(), body.reason().strip());
    }

    record Create(@NotNull @Pattern(regexp = "\\s*[A-Za-z][A-Za-z0-9._-]{2,79}\\s*") String username,
                  @NotBlank @Size(max = 120) String displayName, @Size(max = 80) String jobTitle,
                  @Size(max = 80) String department, @NotEmpty @Size(max = 5) List<@NotBlank String> roles,
                  @NotBlank @Size(max = 200) String reason) {}
    record RoleChange(@NotEmpty @Size(max = 5) List<@NotBlank String> roles, @Size(max = 80) String jobTitle,
                      @Size(max = 80) String department, @NotBlank @Size(max = 200) String reason) {}
    record Reset(@NotBlank @Size(max = 200) String reason) {}
    record PermissionChange(@NotNull StaffDirectory.Effect effect, @NotBlank @Size(max = 200) String reason) {}
    record ActiveChange(@NotNull Boolean active, @NotBlank @Size(max = 200) String reason) {}
}
