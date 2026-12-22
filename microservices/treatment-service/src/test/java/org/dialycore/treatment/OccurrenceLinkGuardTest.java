package org.dialycore.treatment;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class OccurrenceLinkGuardTest {
    private static final String BEARER = "Bearer synthetic-staff";
    private static final OffsetDateTime START = OffsetDateTime.parse("2026-12-22T08:00:00Z");
    private final TreatmentSheets sheets = mock(TreatmentSheets.class);
    private final PatientClient patients = mock(PatientClient.class);
    private final OrdersPrescriptionClient orders = mock(OrdersPrescriptionClient.class);
    private final JwtAuthenticationToken actor = mock(JwtAuthenticationToken.class);
    private final UUID session = UUID.randomUUID();
    private final UUID patient = UUID.randomUUID();
    private final UUID occurrence = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();

    @Test
    void rejectsAnExplicitLinkBeforeWritingADraft() {
        var input = new TreatmentSheet.Create(patient, null, occurrence);
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> controller(true).create(input, BEARER, null, key, actor))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verifyNoInteractions(sheets, patients, orders);
    }

    @Test
    void stillCreatesAnUnlinkedDraftWithAPlannedStartTime() {
        var input = new TreatmentSheet.Create(patient, START, null);
        var draft = draft(null);
        when(patients.verify(patient, BEARER)).thenReturn(new PatientClient.Reference(patient, "DEMO-HOSP-000001", "ACTIVE"));
        when(sheets.create(eq(input), eq(actor), any(UUID.class), eq(key))).thenReturn(draft);

        var created = controller(true).create(input, BEARER, null, key, actor);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isEqualTo(draft);
        assertThat(draft.scheduleOccurrenceId()).isNull();
        verifyNoInteractions(orders);
    }

    @Test
    void rejectsAnAttemptToAddTheLinkWithATreatmentUpdate() {
        when(sheets.get(session)).thenReturn(draft(null));
        var input = new TreatmentSheet.Update(0, TreatmentSheet.State.DRAFT, null, null, null, null, null, occurrence);
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> controller(true).update(session, input, BEARER, null, actor))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(sheets).get(session);
        verifyNoMoreInteractions(sheets);
        verifyNoInteractions(patients, orders);
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void doesNotStartAnAlreadyLinkedDraftWithoutVerification(boolean ordersRequired) {
        when(sheets.get(session)).thenReturn(draft(occurrence));
        var input = new TreatmentSheet.Update(0, TreatmentSheet.State.IN_PROGRESS, START, null, null, null);
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> controller(ordersRequired).update(session, input, BEARER, null, actor))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(sheets).get(session);
        verifyNoMoreInteractions(sheets);
        verifyNoInteractions(patients, orders);
    }

    private TreatmentSheetController controller(boolean ordersRequired) {
        return new TreatmentSheetController(sheets, patients, orders, ordersRequired);
    }

    private TreatmentSheet draft(UUID occurrenceId) {
        return new TreatmentSheet(session, patient, TreatmentSheet.State.DRAFT, START, null, null, null, null,
                0, null, null, null, null, null, occurrenceId);
    }
}
