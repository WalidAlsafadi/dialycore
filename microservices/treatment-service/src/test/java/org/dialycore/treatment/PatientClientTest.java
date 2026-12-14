package org.dialycore.treatment;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PatientClientTest {
    private final UUID patientId = UUID.randomUUID();
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final PatientClient client = new PatientClient(builder);

    @Test
    void verifiesPatientViaDiscoveryServiceName() {
        server.expect(requestTo("http://patient-service/internal/patients/" + patientId))
                .andRespond(withSuccess("""
                        {"patientId":"%s","hospitalPatientNumber":"DEMO-HOSP-000001"}
                        """.formatted(patientId), MediaType.APPLICATION_JSON));

        assertThat(client.verify(patientId).hospitalPatientNumber()).isEqualTo("DEMO-HOSP-000001");
        server.verify();
    }

    @Test
    void distinguishesAnUnknownPatientFromAnUnavailableService() {
        String path = "http://patient-service/internal/patients/" + patientId;
        server.expect(requestTo(path)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(path)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> client.verify(patientId))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThatExceptionOfType(ResponseStatusException.class).isThrownBy(() -> client.verify(patientId))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        server.verify();
    }
}
