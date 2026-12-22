package org.dialycore.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class AuditIngestionControllerTest {
    private final AuditIngestionController controller = new AuditIngestionController(null, null);
    private final UUID session = UUID.randomUUID();

    @Test
    void readsOnlyTypedEventFields() {
        var event = controller.decode(payload(""));
        assertThat(event.entityId()).isEqualTo(session);
        assertThat(event.action().category()).isEqualTo("CLINICAL_MUTATION");
        assertThat(event.occurredAt().toString()).isEqualTo("2026-12-22T08:00:00.123456Z");
    }

    @Test
    void rejectsFreeTextAndUnapprovedPayloadFields() {
        for (String extra : new String[]{",\"actorNameSnapshot\":\"Synthetic label\"",
                ",\"reason\":\"Synthetic clinical note\"", ",\"metadata\":{\"note\":\"Synthetic\"}"}) {
            assertThatThrownBy(() -> controller.decode(payload(extra)))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            rejected -> assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }

    @Test
    void rejectsOversizedPayload() {
        assertThatThrownBy(() -> controller.decode(new byte[4097]))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        rejected -> assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE));
    }

    @Test
    void rejectsNumericAndDuplicateActionFields() {
        var json = new String(payload(""), StandardCharsets.UTF_8);
        var ordinal = json.replace("\"SHEET_SIGNED\"", "2").getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> controller.decode(ordinal)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.decode(payload(",\"action\":\"SHEET_SIGNED\"")))
                .isInstanceOf(ResponseStatusException.class);
    }

    private byte[] payload(String extra) {
        return """
                {"eventId":"%s","sourceService":"treatment-service","action":"SHEET_SIGNED","actorUserId":"%s",
                 "patientId":"%s","entityId":"%s","occurredAt":"2026-12-22T09:00:00.123456789+01:00",
                 "sessionId":"%s","revision":3%s}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), session, session, extra)
                .getBytes(StandardCharsets.UTF_8);
    }
}
