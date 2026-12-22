package org.dialycore.orders;

import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.UUID;

@Component
class OrderPatients {
    private final LoadBalancerClient discovery;
    private final RestClient client;

    OrderPatients(LoadBalancerClient discovery) {
        this.discovery = discovery;
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(requests).build();
    }

    void verify(UUID patientId, String authorization) {
        var service = discovery.choose("patient-service");
        if (service == null) throw unavailable();
        try {
            var patient = client.get().uri(service.getUri().resolve("/internal/patients/" + patientId))
                    .header(HttpHeaders.AUTHORIZATION, authorization).retrieve().body(Reference.class);
            if (patient == null || !patientId.equals(patient.patientId())) throw unavailable();
        } catch (HttpClientErrorException.NotFound exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Patient does not exist");
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Patient verification is unavailable");
    }

    record Reference(UUID patientId) {}
}
