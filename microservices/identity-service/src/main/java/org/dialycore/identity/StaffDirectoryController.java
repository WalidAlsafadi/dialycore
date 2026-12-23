package org.dialycore.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/identity")
class StaffDirectoryController {
    private final StaffDirectory directory;

    StaffDirectoryController(StaffDirectory directory) {
        this.directory = directory;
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

    record PermissionChange(@NotNull StaffDirectory.Effect effect, @NotBlank @Size(max = 200) String reason) {}
    record ActiveChange(@NotNull Boolean active, @NotBlank @Size(max = 200) String reason) {}
}
