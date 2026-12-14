package org.dialycore.treatment;

import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Component
class PatientClient {
    private final RestClient client;

    PatientClient(@LoadBalanced RestClient.Builder builder) {
        client = builder.baseUrl("http://patient-service").build();
    }

    Reference verify(UUID patientId) {
        Reference reference;
        try {
            reference = client.get().uri("/internal/patients/{id}", patientId)
                    .retrieve().body(Reference.class);
        } catch (HttpClientErrorException.NotFound exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Patient does not exist");
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Patient lookup is unavailable", exception);
        }

        if (reference == null || !patientId.equals(reference.patientId())
                || reference.hospitalPatientNumber() == null
                || !reference.hospitalPatientNumber().matches("DEMO-HOSP-[0-9]{6}")) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Patient lookup returned invalid data");
        }
        return reference;
    }

    record Reference(UUID patientId, String hospitalPatientNumber) {}
}
