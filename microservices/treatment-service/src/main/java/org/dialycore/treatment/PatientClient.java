package org.dialycore.treatment;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

@Component
class PatientClient {
    private final RestClient client;
    private final LoadBalancerClient discovery;

    PatientClient(RestClient patientRestClient, LoadBalancerClient discovery) {
        this.client = patientRestClient;
        this.discovery = discovery;
    }

    Reference verify(UUID patientId) {
        return verify(patientId, null);
    }

    Reference verify(UUID patientId, String authorization) {
        ServiceInstance patientService = discovery.choose("patient-service");
        if (patientService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Patient Service is unavailable");
        }
        URI lookup = UriComponentsBuilder.fromUri(patientService.getUri())
                .pathSegment("internal", "patients", patientId.toString()).build().toUri();

        Reference reference;
        try {
            var request = client.get().uri(lookup);
            if (authorization != null) {
                request.header(HttpHeaders.AUTHORIZATION, authorization);
            }
            reference = request.retrieve().body(Reference.class);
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

    static void requireActive(Reference patient) {
        if (!"ACTIVE".equals(patient.status())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Patient ACTIVE status could not be confirmed");
        }
    }

    record Reference(UUID patientId, String hospitalPatientNumber, String status) {
        Reference(UUID patientId, String hospitalPatientNumber) {
            this(patientId, hospitalPatientNumber, null);
        }
    }
}
