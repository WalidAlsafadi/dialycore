package org.dialycore.treatment;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.dialycore.security.TreatmentWorkload;
import org.dialycore.security.AttendanceEvent;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
class SchedulingOccurrenceClient {
    static final String LOOKUP = "/internal/schedule-occurrences/";
    private final LoadBalancerClient discovery;
    private final RestClient https;

    @Autowired
    SchedulingOccurrenceClient(LoadBalancerClient discovery, ObjectProvider<SslBundles> ssl,
            @Value("${dialycore.scheduling.lookup-enabled:false}") boolean enabled) {
        this(discovery, enabled ? httpsClient(ssl.getObject()) : null);
    }

    SchedulingOccurrenceClient(LoadBalancerClient discovery, RestClient https) {
        this.discovery = discovery;
        this.https = https;
    }

    void verify(UUID occurrenceId, UUID patientId) {
        if (https == null) throw unavailable();
        var scheduling = address("scheduling-service", LOOKUP + occurrenceId);
        String token = issueToken(TreatmentWorkload.TOKEN_PATH);
        Reference reference;
        try {
            reference = https.get().uri(scheduling).headers(headers -> headers.setBearerAuth(token))
                    .retrieve().body(Reference.class);
        } catch (HttpClientErrorException.NotFound exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Scheduling occurrence does not exist");
        } catch (RestClientException exception) {
            throw unavailable();
        }
        if (reference == null || !occurrenceId.equals(reference.occurrenceId()) || reference.patientId() == null
                || reference.appointmentDate() == null || reference.period() == null || reference.status() == null) {
            throw unavailable();
        }
        if (!patientId.equals(reference.patientId())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Scheduling occurrence belongs to a different patient");
        }
        if (!"SCHEDULED".equals(reference.status())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Scheduling occurrence must be SCHEDULED");
        }
    }

    AttendanceEvent.Result confirm(AttendanceEvent event) {
        if (https == null) throw unavailable();
        var target = address("scheduling-service", AttendanceEvent.CONFIRM_PATH);
        var token = issueToken(TreatmentWorkload.ATTENDANCE_TOKEN_PATH);
        try {
            var result = https.post().uri(target).headers(headers -> headers.setBearerAuth(token))
                    .body(event).retrieve().body(AttendanceEvent.Result.class);
            if (result == null || !event.eventId().equals(result.eventId()) || result.outcome() == null) throw unavailable();
            return result;
        } catch (HttpClientErrorException.UnprocessableEntity | HttpClientErrorException.Conflict rejected) {
            return new AttendanceEvent.Result(event.eventId(), AttendanceEvent.Outcome.CONFLICT, "SOURCE_EVENT_REJECTED");
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private String issueToken(String path) {
        try {
            var issued = https.post().uri(address("identity-service", path))
                    .retrieve().body(Token.class);
            if (issued == null || issued.accessToken() == null || issued.accessToken().isBlank()) throw unavailable();
            return issued.accessToken();
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private URI address(String serviceId, String path) {
        var service = discovery.choose(serviceId);
        if (service == null) throw unavailable();
        try {
            int port = Integer.parseInt(service.getMetadata().get("workload-tls-port"));
            if (port < 1 || port > 65535) throw unavailable();
            return UriComponentsBuilder.newInstance().scheme("https").host(service.getHost()).port(port)
                    .path(path).build().toUri();
        } catch (IllegalArgumentException exception) {
            throw unavailable();
        }
    }

    private static RestClient httpsClient(SslBundles ssl) {
        var http = HttpClient.newBuilder().sslContext(ssl.getBundle("treatment-workload").createSslContext())
                .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().requestFactory(requests).build();
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Authenticated Scheduling occurrence verification is unavailable");
    }

    record Token(String accessToken) {}
    record Reference(UUID occurrenceId, UUID patientId, LocalDate appointmentDate, String period, String status) {}
}
