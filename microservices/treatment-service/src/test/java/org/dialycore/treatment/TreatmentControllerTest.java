package org.dialycore.treatment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TreatmentControllerTest {
    private final UUID patientId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final TreatmentRepository repository = mock(TreatmentRepository.class);
    private final PatientClient patients = mock(PatientClient.class);
    private MockMvc mvc;

    @BeforeEach
    void configureMvc() {
        mvc = MockMvcBuilders.standaloneSetup(new TreatmentController(repository, patients))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @Test
    void createsReadsAndListsPerformedSession() throws Exception {
        OffsetDateTime started = OffsetDateTime.parse("2026-07-08T08:00:00Z");
        DialysisSession session = new DialysisSession(sessionId, patientId, DialysisSession.Kind.PERFORMED,
                null, started, started.plusHours(4), OffsetDateTime.now());
        when(patients.verify(patientId)).thenReturn(new PatientClient.Reference(patientId, "DEMO-HOSP-000001"));
        when(repository.insert(any())).thenReturn(session);
        when(repository.find(sessionId)).thenReturn(Optional.of(session));
        when(repository.byPatient(patientId, 25, 0)).thenReturn(List.of(session));

        mvc.perform(post("/api/dialysis-sessions").contentType(MediaType.APPLICATION_JSON).content(performed()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/dialysis-sessions/" + sessionId))
                .andExpect(header().string("X-Verified-Patient-Number", "DEMO-HOSP-000001"));
        mvc.perform(get("/api/dialysis-sessions/{id}", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PERFORMED"));
        mvc.perform(get("/api/dialysis-sessions").param("patientId", patientId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sessionId").value(sessionId.toString()));
    }

    @Test
    void rejectsPlannedSessionWithActualTimesAndReversedPerformedTimes() throws Exception {
        for (String invalid : List.of(
                performed().replace("PERFORMED", "PLANNED"),
                performed().replace("12:00", "07:00"))) {
            mvc.perform(post("/api/dialysis-sessions").contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(patients, repository);
    }

    @Test
    void cannotStoreSessionWhenPatientLookupFails() throws Exception {
        when(patients.verify(patientId))
                .thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT))
                .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));

        mvc.perform(post("/api/dialysis-sessions").contentType(MediaType.APPLICATION_JSON).content(performed()))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(post("/api/dialysis-sessions").contentType(MediaType.APPLICATION_JSON).content(performed()))
                .andExpect(status().isServiceUnavailable());
        verifyNoInteractions(repository);
    }

    private String performed() {
        return """
                {"patientId":"%s","kind":"PERFORMED",
                 "startedAt":"2026-07-08T08:00:00Z","endedAt":"2026-07-08T12:00:00Z"}
                """.formatted(patientId);
    }
}
