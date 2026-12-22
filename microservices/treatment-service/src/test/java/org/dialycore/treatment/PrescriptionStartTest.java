package org.dialycore.treatment;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PrescriptionStartTest {
    private final TreatmentSheets sheets = mock(TreatmentSheets.class);
    private final PatientClient patients = mock(PatientClient.class);
    private final OrdersPrescriptionClient orders = mock(OrdersPrescriptionClient.class);
    private final JwtAuthenticationToken actor = mock(JwtAuthenticationToken.class);
    private final TreatmentSheetController controller = new TreatmentSheetController(sheets, patients, orders,
            mock(SchedulingOccurrenceClient.class), true);
    private final UUID patient = UUID.randomUUID();
    private final UUID session = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();

    @Test
    void startRejectsUnknownEligibilityWithoutReadingOrders() {
        stubDraft(null);
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> controller.update(session, start(), "Bearer test", null, actor))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        verifyNoInteractions(orders);
    }

    @Test
    void startPassesTheVerifiedSnapshotToTheTreatmentTransaction() {
        stubDraft("ACTIVE");
        var snapshot = new TreatmentSheet.PrescribedSettings(new BigDecimal("70.5"), null, null, null, null, null, null, null);
        when(orders.verify(version, patient, "Bearer test")).thenReturn(snapshot);
        var update = start();

        controller.update(session, update, "Bearer test", null, actor);

        verify(sheets).update(eq(session), eq(update), eq(actor), any(UUID.class), eq(snapshot));
    }

    private void stubDraft(String status) {
        when(sheets.get(session)).thenReturn(new TreatmentSheet(session, patient, TreatmentSheet.State.DRAFT,
                null, null, null, null, null, 0, null, null, null, null, null, null, null, null));
        when(patients.verify(patient, "Bearer test")).thenReturn(new PatientClient.Reference(patient, "DEMO-HOSP-000001", status));
    }

    private TreatmentSheet.Update start() {
        return new TreatmentSheet.Update(0, TreatmentSheet.State.IN_PROGRESS,
                OffsetDateTime.parse("2026-07-08T08:15:00Z"), null, null, null, version, null, null);
    }
}
