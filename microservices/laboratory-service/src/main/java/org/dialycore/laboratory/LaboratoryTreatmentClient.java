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
class LaboratoryTreatmentClient {
    private final LoadBalancerClient discovery;
    private final RestClient treatment;

    LaboratoryTreatmentClient(LoadBalancerClient discovery) {
        this.discovery = discovery;
        var timeout = new SimpleClientHttpRequestFactory();
        timeout.setConnectTimeout(Duration.ofSeconds(2));
        timeout.setReadTimeout(Duration.ofSeconds(3));
        this.treatment = RestClient.builder().requestFactory(timeout).build();
    }

    void verify(UUID sessionId, UUID patientId, UUID correlation, Jwt staff) {
        var instance = discovery.choose("treatment-service");
        if (instance == null) throw unavailable();
        Reference reference;
        try {
            reference = treatment.get().uri(instance.getUri().resolve("/internal/treatment-sheets/" + sessionId + "/laboratory-reference"))
                    .headers(headers -> headers.setBearerAuth(staff.getTokenValue()))
                    .header("X-Request-Id", correlation.toString()).retrieve().body(Reference.class);
        } catch (HttpClientErrorException.NotFound missing) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Treatment sheet does not exist");
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden denied) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Treatment reference access denied");
        } catch (RestClientException failed) {
            throw unavailable();
        }
        if (reference == null || !sessionId.equals(reference.sessionId()) || reference.patientId() == null) throw unavailable();
        if (!patientId.equals(reference.patientId())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Treatment sheet belongs to a different patient");
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Treatment reference could not be verified");
    }

    private record Reference(UUID sessionId, UUID patientId) {}
}
