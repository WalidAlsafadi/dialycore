package org.dialycore.patient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.dialycore.patient.PatientLifecycle.Discontinuation.KIDNEY_TRANSPLANTATION;
import static org.dialycore.patient.PatientLifecycle.Status.*;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class PatientLifecycleRulesTest {
    @Test
    void allowsInitialClassificationAndDocumentedInactivation() {
        assertThatCode(() -> PatientLifecycle.validate(null, change(ACTIVE))).doesNotThrowAnyException();
        assertThatCode(() -> PatientLifecycle.validate("ACTIVE", change(TEMPORARILY_INACTIVE))).doesNotThrowAnyException();
        assertThatCode(() -> PatientLifecycle.validate("ACTIVE", change(TRANSFERRED))).doesNotThrowAnyException();
        assertThatCode(() -> PatientLifecycle.validate("TRANSFERRED", change(DECEASED))).doesNotThrowAnyException();
    }

    @Test
    void requiresTheApprovedDiscontinuationCategory() {
        fails("ACTIVE", change(DIALYSIS_DISCONTINUED), HttpStatus.UNPROCESSABLE_CONTENT);
        fails("ACTIVE", new PatientLifecycle.Change(TRANSFERRED, "Synthetic reason", KIDNEY_TRANSPLANTATION),
                HttpStatus.UNPROCESSABLE_CONTENT);
        assertThatCode(() -> PatientLifecycle.validate("ACTIVE",
                new PatientLifecycle.Change(DIALYSIS_DISCONTINUED, "Synthetic reason", KIDNEY_TRANSPLANTATION)))
                .doesNotThrowAnyException();
    }

    @Test
    void requiresSeparateReactivationAndDeathCorrectionWorkflow() {
        fails("TEMPORARILY_INACTIVE", change(ACTIVE), HttpStatus.CONFLICT);
        fails("DECEASED", change(TRANSFERRED), HttpStatus.CONFLICT);
        fails("ACTIVE", change(ACTIVE), HttpStatus.CONFLICT);
    }

    private static PatientLifecycle.Change change(PatientLifecycle.Status status) {
        return new PatientLifecycle.Change(status, "Synthetic reason", null);
    }

    private static void fails(String previous, PatientLifecycle.Change change, HttpStatus status) {
        assertThatExceptionOfType(ResponseStatusException.class)
                .isThrownBy(() -> PatientLifecycle.validate(previous, change))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(status));
    }
}
