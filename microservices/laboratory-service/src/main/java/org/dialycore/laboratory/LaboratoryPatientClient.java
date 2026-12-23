package org.dialycore.laboratory;

import java.time.Duration;
import java.util.UUID;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Component
class LaboratoryPatientClient {
    private final LoadBalancerClient discovery;
    private final RestClient patient;

    LaboratoryPatientClient(LoadBalancerClient discovery) {
        this.discovery = discovery;
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.patient = RestClient.builder().requestFactory(requests).build();
    }

    void requireActive(UUID id, Jwt staff) {
        var instance = discovery.choose("patient-service");
        if (instance == null) throw unavailable();
        Reference reference;
        try {
            reference = patient.get().uri(instance.getUri().resolve("/internal/patients/" + id))
                    .headers(headers -> headers.setBearerAuth(staff.getTokenValue())).retrieve().body(Reference.class);
        } catch (HttpClientErrorException.NotFound missing) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Patient does not exist");
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden denied) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Authorized Patient read access is required");
        } catch (RestClientException failed) {
            throw unavailable();
        }
        if (reference == null || !id.equals(reference.patientId())) throw unavailable();
        if (!"ACTIVE".equals(reference.status())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "An ACTIVE patient is required for Laboratory recording");
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Patient verification is unavailable");
    }

    private record Reference(UUID patientId, String status) {}
}
