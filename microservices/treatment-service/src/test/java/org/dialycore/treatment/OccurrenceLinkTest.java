package org.dialycore.treatment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

class OccurrenceLinkTest {
    private static final String BEARER = "Bearer synthetic-staff";
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-12-22T08:00:00Z");
    private final TreatmentSheets sheets = mock(TreatmentSheets.class);
    private final PatientClient patients = mock(PatientClient.class);
    private final OrdersPrescriptionClient orders = mock(OrdersPrescriptionClient.class);
    private final SchedulingOccurrenceClient scheduling = mock(SchedulingOccurrenceClient.class);
    private final TreatmentSheetController controller = new TreatmentSheetController(sheets, patients, orders, scheduling, true);
    private final JwtAuthenticationToken actor = mock(JwtAuthenticationToken.class);
    private final UUID session = UUID.randomUUID();
    private final UUID patient = UUID.randomUUID();
    private final UUID occurrence = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();

    @Test
    void verifiesPatientAndOccurrenceBeforeCreatingLinkedDraft() {
        activePatient();
        var input = new TreatmentSheet.Create(patient, START, occurrence, null);
        when(sheets.create(eq(input), eq(actor), any(UUID.class), eq(key))).thenReturn(draft(occurrence));

        var response = controller.create(input, BEARER, null, key, actor);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().scheduleOccurrenceId()).isEqualTo(occurrence);
        var sequence = inOrder(patients, scheduling, sheets);
        sequence.verify(patients).verify(patient, BEARER);
        sequence.verify(scheduling).verify(occurrence, patient);
        sequence.verify(sheets).create(eq(input), eq(actor), any(UUID.class), eq(key));
    }

    @Test
    void replaysExistingDraftWithoutASecondBookingCheck() {
        activePatient();
        var input = new TreatmentSheet.Create(patient, START, occurrence, null);
        when(sheets.replay(input, actor, key)).thenReturn(Optional.of(draft(occurrence)));
        assertThat(controller.create(input, BEARER, null, key, actor).getBody().scheduleOccurrenceId()).isEqualTo(occurrence);
        verifyNoInteractions(scheduling);
        verify(sheets, never()).create(any(), any(), any(), any());
    }

    @Test
    void createsUnlinkedDraftWithoutScheduling() {
        activePatient();
        var input = new TreatmentSheet.Create(patient, START, null, null);
        when(sheets.create(eq(input), eq(actor), any(UUID.class), eq(key))).thenReturn(draft(null));
        assertThat(controller.create(input, BEARER, null, key, actor).getBody().scheduleOccurrenceId()).isNull();
        verifyNoInteractions(scheduling);
    }

    @Test
    void attachesToAnExistingUnlinkedDraftAndRejectsReplacement() {
        activePatient();
        when(sheets.get(session)).thenReturn(draft(null));
        var input = new TreatmentSheet.Update(0, TreatmentSheet.State.DRAFT, null, null, null, null, null, occurrence, null);
        controller.update(session, input, BEARER, null, actor);
        verify(scheduling).verify(occurrence, patient);
        verify(sheets).update(eq(session), eq(input), eq(actor), any(UUID.class), eq(null));
        when(sheets.get(session)).thenReturn(draft(UUID.randomUUID()));
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> controller.update(session, input, BEARER, null, actor))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void revalidatesStoredOccurrenceAlongsidePatientAndPrescriptionBeforeStart() {
        activePatient();
        when(sheets.get(session)).thenReturn(draft(occurrence));
        UUID version = UUID.randomUUID();
        var input = new TreatmentSheet.Update(0, TreatmentSheet.State.IN_PROGRESS, START, null, null, null, version, null, null);
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)).when(scheduling).verify(occurrence, patient);
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> controller.update(session, input, BEARER, null, actor))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        var sequence = inOrder(patients, orders, scheduling);
        sequence.verify(patients).verify(patient, BEARER);
        sequence.verify(orders).verify(version, patient, BEARER);
        sequence.verify(scheduling).verify(occurrence, patient);
        verify(sheets, never()).update(any(), any(), any(), any(), any());
    }

    private void activePatient() {
        when(patients.verify(patient, BEARER)).thenReturn(new PatientClient.Reference(patient, "DEMO-HOSP-001234", "ACTIVE"));
    }

    private TreatmentSheet draft(UUID occurrenceId) {
        return new TreatmentSheet(session, patient, TreatmentSheet.State.DRAFT, START, null, null, null, null,
                0, null, null, null, null, null, occurrenceId, null, null);
    }
}
