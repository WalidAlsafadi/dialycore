package org.dialycore.treatment;

import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.UUID;

@Component
class OrdersPrescriptionClient {
    private final LoadBalancerClient discovery;
    private final RestClient client;

    OrdersPrescriptionClient(LoadBalancerClient discovery) {
        this.discovery = discovery;
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(requests).build();
    }

    TreatmentSheet.PrescribedSettings verify(UUID versionId, UUID patientId, String bearer) {
        var service = discovery.choose("orders-service");
        if (service == null) throw unavailable();
        Reference reference;
        try {
            reference = client.get().uri(service.getUri().resolve("/internal/prescriptions/" + versionId))
                    .header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(Reference.class);
        } catch (HttpClientErrorException.NotFound exception) {
            throw ineligible();
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden exception) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Prescription verification is not permitted");
        } catch (RestClientException exception) {
            throw unavailable();
        }
        if (reference == null || !versionId.equals(reference.versionId()) || reference.status() == null) {
            throw unavailable();
        }
        if (!patientId.equals(reference.patientId()) || !"ISSUED".equals(reference.status())
                || !reference.acknowledgedByCaller()) {
            throw ineligible();
        }
        if (reference.settings() == null) throw unavailable();
        return reference.settings();
    }

    private static ResponseStatusException ineligible() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                "The patient requires an issued prescription version acknowledged by the starting nurse");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Prescription verification is unavailable");
    }

    record Reference(UUID versionId, UUID patientId, String status, boolean acknowledgedByCaller,
                     TreatmentSheet.PrescribedSettings settings) {}
}
