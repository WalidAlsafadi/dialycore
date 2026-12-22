package org.dialycore.audit;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.dialycore.security.TreatmentAuditEvent;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

@RestController
class AuditIngestionController {
    private static final int MAX_BYTES = 4096;
    private final AuditWorkloadAccess access;
    private final AuditEvents events;
    private final ObjectReader reader;

    AuditIngestionController(AuditWorkloadAccess access, AuditEvents events) {
        this.access = access;
        this.events = events;
        this.reader = JsonMapper.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .build().readerFor(TreatmentAuditEvent.class);
    }

    @PostMapping(path = TreatmentAuditEvent.PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TreatmentAuditEvent.Acknowledgment> ingest(@AuthenticationPrincipal Jwt token, HttpServletRequest request)
            throws IOException {
        access.verify(token, request);
        var event = decode(request.getInputStream().readNBytes(MAX_BYTES + 1));
        if (!token.getSubject().equals(event.sourceService())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Audit event source does not match the authenticated workload");
        }
        return ResponseEntity.status(events.append(event) ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new TreatmentAuditEvent.Acknowledgment(event.eventId()));
    }

    TreatmentAuditEvent decode(byte[] body) {
        if (body.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Audit event exceeds maximum size");
        }
        TreatmentAuditEvent event;
        try {
            event = reader.readValue(body);
        } catch (tools.jackson.core.JacksonException invalid) {
            throw invalidEvent();
        }
        if (event == null || !event.valid()) throw invalidEvent();
        return event;
    }

    private static ResponseStatusException invalidEvent() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Audit event must use the approved redacted Treatment format");
    }
}
