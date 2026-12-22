package org.dialycore.scheduling;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.dialycore.security.AttendanceEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AttendanceConfirmationController {
    private final SchedulingWorkloadAccess workload;
    private final AttendanceSourceClient source;
    private final AttendanceConfirmations confirmations;

    AttendanceConfirmationController(SchedulingWorkloadAccess workload, AttendanceSourceClient source,
                                     AttendanceConfirmations confirmations) {
        this.workload = workload;
        this.source = source;
        this.confirmations = confirmations;
    }

    @PostMapping(AttendanceEvent.CONFIRM_PATH)
    AttendanceEvent.Result confirm(@Valid @RequestBody AttendanceEvent event, @AuthenticationPrincipal Jwt token,
                                   HttpServletRequest request) {
        workload.verify(token, request);
        source.verify(event);
        return confirmations.apply(event, token.getSubject());
    }
}
