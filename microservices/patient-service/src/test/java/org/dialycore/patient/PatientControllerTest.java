package org.dialycore.patient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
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

class PatientControllerTest {
    private static final String INPUT = """
            {
              "firstName":"Demo","lastName":"Testpatient","dateOfBirth":"1980-04-07",
              "gender":"UNKNOWN","governmentId":"DEMO-GOV-00000001",
              "hospitalPatientNumber":"DEMO-HOSP-000001"
            }
            """;

    private final UUID id = UUID.randomUUID();
    private final PatientRepository repository = mock(PatientRepository.class);
    private MockMvc mvc;

    @BeforeEach
    void configureMvc() {
        mvc = MockMvcBuilders.standaloneSetup(new PatientController(repository, 25))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @Test
    void createsReadsAndSearchesSyntheticPatient() throws Exception {
        OffsetDateTime now = OffsetDateTime.now();
        Patient patient = new Patient(id, "Demo", null, "Testpatient",
                LocalDate.parse("1980-04-07"), Patient.Gender.UNKNOWN,
                "DEMO-HOSP-000001", "DEMO-GOV-00000001", null, now, now);
        when(repository.insert(any(), org.mockito.ArgumentMatchers.isNull())).thenReturn(patient);
        when(repository.find(id)).thenReturn(Optional.of(patient));
        when(repository.search("Testpatient", 25, 0)).thenReturn(List.of(patient));
        when(repository.findReference(id)).thenReturn(Optional.of(
                new Patient.Reference(id, patient.hospitalPatientNumber(), "ACTIVE")));

        mvc.perform(post("/api/patients").contentType(MediaType.APPLICATION_JSON).content(INPUT))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/patients/" + id));
        mvc.perform(get("/api/patients/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hospitalPatientNumber").value("DEMO-HOSP-000001"));
        mvc.perform(get("/api/patients").param("search", "Testpatient"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].patientId").value(id.toString()));
        mvc.perform(get("/internal/patients/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.governmentId").doesNotExist());
    }

    @Test
    void rejectsInvalidNamesIdentifiersAndFutureBirthDate() throws Exception {
        for (String invalid : List.of(
                INPUT.replace("Demo", "123"),
                INPUT.replace("Testpatient", ""),
                INPUT.replace("DEMO-HOSP-000001", "000001"),
                INPUT.replace("DEMO-GOV-00000001", "00000001"),
                INPUT.replace("1980-04-07", "3000-04-07"))) {
            mvc.perform(post("/api/patients").contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(repository);
    }

    @Test
    void reportsDuplicateIdentifierAndUnknownPatient() throws Exception {
        when(repository.insert(any(), org.mockito.ArgumentMatchers.isNull())).thenThrow(new DuplicateKeyException("test duplicate"));
        when(repository.find(id)).thenReturn(Optional.empty());

        mvc.perform(post("/api/patients").contentType(MediaType.APPLICATION_JSON).content(INPUT))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/patients/{id}", id))
                .andExpect(status().isNotFound());
    }
}
