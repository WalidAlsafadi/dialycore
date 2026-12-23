package org.dialycore.reporting;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

@Component
class ReportSources {
    private final LoadBalancerClient discovery;
    private final RestClient client;

    ReportSources(LoadBalancerClient discovery) {
        this.discovery = discovery;
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(requests).build();
    }

    JsonNode read(String service, String path, Map<String, ?> query, Jwt actor) {
        var owner = discovery.choose(service);
        if (owner == null) throw new Failure(HttpStatus.SERVICE_UNAVAILABLE);
        var target = UriComponentsBuilder.fromUri(owner.getUri()).path(path);
        query.forEach(target::queryParam);
        try {
            var response = client.get().uri(target.build().toUri())
                    .headers(headers -> headers.setBearerAuth(actor.getTokenValue())).retrieve().body(JsonNode.class);
            if (response != null && !response.isNull()) return response;
        } catch (RestClientResponseException rejected) {
            int status = rejected.getStatusCode().value();
            if (status == 401 || status == 403) throw new Failure(HttpStatus.FORBIDDEN);
            if (status == 404) throw new Failure(HttpStatus.NOT_FOUND);
        } catch (RestClientException unavailable) {
            throw new Failure(HttpStatus.SERVICE_UNAVAILABLE);
        }
        throw new Failure(HttpStatus.SERVICE_UNAVAILABLE);
    }

    static class Failure extends RuntimeException {
        private final HttpStatus status;

        Failure(HttpStatus status) {
            this.status = status;
        }

        HttpStatus status() {
            return status;
        }
    }
}
