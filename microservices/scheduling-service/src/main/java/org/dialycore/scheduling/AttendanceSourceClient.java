package org.dialycore.scheduling;

import java.net.http.HttpClient;
import java.time.Duration;
import org.dialycore.security.AttendanceEvent;
import org.springframework.beans.factory.ObjectProvider;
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
class AttendanceSourceClient {
    private final LoadBalancerClient discovery;
    private final RestClient client;

    AttendanceSourceClient(LoadBalancerClient discovery, ObjectProvider<SslBundles> bundles,
            @Value("${dialycore.scheduling.attendance-enabled:false}") boolean enabled) {
        this.discovery = discovery;
        if (enabled) {
            var http = HttpClient.newBuilder().sslContext(bundles.getObject().getBundle("scheduling-attendance").createSslContext())
                    .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
            var requests = new JdkClientHttpRequestFactory(http);
            requests.setReadTimeout(Duration.ofSeconds(3));
            client = RestClient.builder().requestFactory(requests).build();
        } else {
            client = null;
        }
    }

    void verify(AttendanceEvent event) {
        if (client == null) throw unavailable();
        var instance = discovery.choose("treatment-service");
        if (instance == null) throw unavailable();
        int port;
        try {
            port = Integer.parseInt(instance.getMetadata().get("workload-tls-port"));
        } catch (NumberFormatException exception) {
            throw unavailable();
        }
        if (port < 1 || port > 65535) throw unavailable();
        var uri = UriComponentsBuilder.newInstance().scheme("https").host(instance.getHost()).port(port)
                .path(AttendanceEvent.SOURCE_PATH).pathSegment(event.eventId().toString()).build().toUri();
        AttendanceEvent committed;
        try {
            committed = client.get().uri(uri).retrieve().body(AttendanceEvent.class);
        } catch (HttpClientErrorException.NotFound exception) {
            throw rejected();
        } catch (RestClientException exception) {
            throw unavailable();
        }
        if (!event.equals(committed)) throw rejected();
    }

    private static ResponseStatusException rejected() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Attendance event does not match a committed Treatment start");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Treatment attendance source is unavailable");
    }
}
