package org.dialycore.treatment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class SchedulingOccurrenceClientTest {
    private final UUID occurrence = UUID.randomUUID();
    private final UUID patient = UUID.randomUUID();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final LoadBalancerClient discovery = mock(LoadBalancerClient.class);
    private final SchedulingOccurrenceClient client = new SchedulingOccurrenceClient(discovery, builder.build());

    @BeforeEach
    void discover() {
        when(discovery.choose("identity-service")).thenReturn(new DefaultServiceInstance("identity-1",
                "identity-service", "identity-private", 8080, false, Map.of("workload-tls-port", "8443")));
        when(discovery.choose("scheduling-service")).thenReturn(new DefaultServiceInstance("scheduling-1",
                "scheduling-service", "scheduling-private", 8080, false, Map.of("workload-tls-port", "8445")));
    }

    @Test
    void usesOnlyTheWorkloadTokenOnTheDiscoveredTlsEndpoints() {
        response(patient, "SCHEDULED");
        client.verify(occurrence, patient);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MISSED", "ATTENDED", "CANCELLED", "RESCHEDULED", "UNKNOWN"})
    void rejectsIneligibleAppointments(String status) {
        response(patient, status);
        assertFailure(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void rejectsAnotherPatientsAppointment() {
        response(UUID.randomUUID(), "SCHEDULED");
        assertFailure(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void rejectsUnknownAppointment() {
        issue();
        server.expect(requestTo("https://scheduling-private:8445/internal/schedule-occurrences/" + occurrence))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertFailure(HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void failsClosedWhenWorkloadTokenIsDeniedOrSchedulingIsUnavailable() {
        issue();
        server.expect(requestTo("https://scheduling-private:8445/internal/schedule-occurrences/" + occurrence))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE);
        when(discovery.choose("scheduling-service")).thenReturn(null);
        assertFailure(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private void response(UUID owner, String status) {
        issue();
        server.expect(requestTo("https://scheduling-private:8445/internal/schedule-occurrences/" + occurrence))
                .andExpect(header("Authorization", "Bearer fixture-workload-token"))
                .andRespond(withSuccess("""
                        {"occurrenceId":"%s","patientId":"%s","appointmentDate":"2026-12-22","period":"AM","status":"%s"}
                        """.formatted(occurrence, owner, status), MediaType.APPLICATION_JSON));
    }

    private void issue() {
        server.expect(requestTo("https://identity-private:8443/internal/workload-token")).andExpect(method(HttpMethod.POST))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess("{\"accessToken\":\"fixture-workload-token\"}", MediaType.APPLICATION_JSON));
    }

    private void assertFailure(HttpStatus status) {
        assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> client.verify(occurrence, patient))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(status));
        server.verify();
    }
}
