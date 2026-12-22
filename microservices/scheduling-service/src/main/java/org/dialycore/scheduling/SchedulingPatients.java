package org.dialycore.scheduling;

import java.util.UUID;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Component
class SchedulingPatients {
    private final LoadBalancerClient discovery;
    private final RestClient client;

    SchedulingPatients(LoadBalancerClient discovery, RestClient patientRestClient) {
        this.discovery = discovery;
        this.client = patientRestClient;
    }

    void verify(UUID patientId, UUID correlation, JwtAuthenticationToken actor) {
        var service = discovery.choose("patient-service");
        if (service == null) throw unavailable();
        try {
            var reference = client.get().uri(service.getUri().resolve("/internal/patients/" + patientId))
                    .headers(headers -> headers.setBearerAuth(actor.getToken().getTokenValue()))
                    .header("X-Correlation-Id", correlation.toString()).retrieve().body(Reference.class);
            if (reference == null || !patientId.equals(reference.patientId())) throw unavailable();
            if (!"ACTIVE".equals(reference.status())) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "An active patient is required");
            }
        } catch (HttpClientErrorException.NotFound exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Patient does not exist");
        } catch (HttpClientErrorException.Forbidden exception) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Patient lookup permission is required");
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Patient verification is unavailable");
    }

    record Reference(UUID patientId, String status) {}
}
