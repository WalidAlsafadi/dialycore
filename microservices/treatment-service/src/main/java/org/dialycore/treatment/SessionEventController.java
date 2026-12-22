package org.dialycore.treatment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/treatment-sheets/{session}")
@ConditionalOnProperty(name = "dialycore.staff.enabled", havingValue = "true")
class SessionEventController {
    private final SessionEvents events;

    SessionEventController(SessionEvents events) {
        this.events = events;
    }

    @PostMapping("/complications")
    ResponseEntity<SessionComplication> recordComplication(@PathVariable UUID session,
            @Valid @RequestBody SessionComplication.Create input, @RequestHeader("Idempotency-Key") UUID key,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        var entry = events.recordComplication(session, input, actor, key, correlation(request));
        return ResponseEntity.created(location(session, "complications", entry.complicationId())).body(entry);
    }

    @PostMapping("/interventions")
    ResponseEntity<SessionIntervention> recordIntervention(@PathVariable UUID session,
            @Valid @RequestBody SessionIntervention.Create input, @RequestHeader("Idempotency-Key") UUID key,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        var entry = events.recordIntervention(session, input, actor, key, correlation(request));
        return ResponseEntity.created(location(session, "interventions", entry.interventionId())).body(entry);
    }

    @GetMapping("/complications/{id}")
    SessionComplication complication(@PathVariable UUID session, @PathVariable UUID id,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        return events.complication(session, id, actor, correlation(request));
    }

    @GetMapping("/interventions/{id}")
    SessionIntervention intervention(@PathVariable UUID session, @PathVariable UUID id,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        return events.intervention(session, id, actor, correlation(request));
    }

    @GetMapping("/complications")
    List<SessionComplication> complications(@PathVariable UUID session,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit, @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        return events.complications(session, limit, offset, actor, correlation(request));
    }

    @GetMapping("/interventions")
    List<SessionIntervention> interventions(@PathVariable UUID session,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit, @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestHeader(value = "X-Request-Id", required = false) UUID request, JwtAuthenticationToken actor) {
        return events.interventions(session, limit, offset, actor, correlation(request));
    }

    private static URI location(UUID session, String collection, UUID id) {
        return URI.create("/api/treatment-sheets/" + session + "/" + collection + "/" + id);
    }

    private static UUID correlation(UUID request) {
        return request == null ? UUID.randomUUID() : request;
    }
}
