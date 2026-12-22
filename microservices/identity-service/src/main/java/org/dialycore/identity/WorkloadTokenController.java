package org.dialycore.identity;

import static org.dialycore.security.TreatmentWorkload.*;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WorkloadTokenController {
    private final WorkloadTokens tokens;

    WorkloadTokenController(WorkloadTokens tokens) {
        this.tokens = tokens;
    }

    @PostMapping(TOKEN_PATH)
    ResponseEntity<WorkloadTokens.Token> issue(HttpServletRequest request) {
        return issue(request, SCOPE);
    }

    @PostMapping(ATTENDANCE_TOKEN_PATH)
    ResponseEntity<WorkloadTokens.Token> issueAttendance(HttpServletRequest request) {
        return issue(request, ATTENDANCE_SCOPE);
    }

    @PostMapping(AUDIT_TOKEN_PATH)
    ResponseEntity<WorkloadTokens.Token> issueAudit(HttpServletRequest request) {
        return issue(request, AUDIT_SCOPE);
    }

    private ResponseEntity<WorkloadTokens.Token> issue(HttpServletRequest request, String scope) {
        var certificate = presentedCertificate(request).orElseThrow(WorkloadTokens::unauthorized);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tokens.issue(certificate, scope));
    }

    @GetMapping(CURRENT_PATH)
    ResponseEntity<Void> current(@AuthenticationPrincipal Jwt token) {
        tokens.checkCurrent(token);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
