package org.dialycore.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class SchedulingPatientsTest {
    private final UUID patient = UUID.randomUUID();
    private final UUID correlation = UUID.randomUUID();
    private final String url = "http://registered-patient:8181/internal/patients/" + patient;
    private final LoadBalancerClient discovery = mock(LoadBalancerClient.class);
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SchedulingPatients patients = new SchedulingPatients(discovery, builder.build());
    private final JwtAuthenticationToken actor = new JwtAuthenticationToken(
            Jwt.withTokenValue("synthetic-staff-token").header("alg", "none").subject(UUID.randomUUID().toString()).build());

    @BeforeEach
    void register() {
        when(discovery.choose("patient-service")).thenReturn(
                new DefaultServiceInstance("patient-1", "patient-service", "registered-patient", 8181, false));
    }

    @Test
    void verifiesMatchingActivePatientWithStaffAndCorrelationHeaders() {
        server.expect(requestTo(url)).andExpect(header("Authorization", "Bearer synthetic-staff-token"))
                .andExpect(header("X-Correlation-Id", correlation.toString()))
                .andRespond(withSuccess("{\"patientId\":\"%s\",\"status\":\"ACTIVE\"}".formatted(patient),
                        MediaType.APPLICATION_JSON));
        patients.verify(patient, correlation, actor);
        server.verify();
    }

    @Test
    void rejectsMissingInactiveAndUnclassifiedPatients() {
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(url)).andRespond(withSuccess(
                "{\"patientId\":\"%s\",\"status\":\"TRANSFERRED\"}".formatted(patient), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(
                "{\"patientId\":\"%s\"}".formatted(patient), MediaType.APPLICATION_JSON));
        for (int request = 0; request < 3; request++) assertFailure(HttpStatus.UNPROCESSABLE_CONTENT);
        server.verify();
    }

    @Test
    void failsClosedForDeniedInvalidAndUnavailableReferences() {
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.FORBIDDEN));
        server.expect(requestTo(url)).andRespond(withSuccess(
                "{\"patientId\":\"%s\",\"status\":\"ACTIVE\"}".formatted(UUID.randomUUID()), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertFailure(HttpStatus.FORBIDDEN);
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE);
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE);
        server.verify();
        when(discovery.choose("patient-service")).thenReturn(null);
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private void assertFailure(HttpStatus status) {
        assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> patients.verify(patient, correlation, actor))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(status));
    }
}
