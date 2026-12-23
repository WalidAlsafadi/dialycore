package org.dialycore.reporting;

import org.dialycore.security.ReportingAuditEvent;
import org.dialycore.security.WorkloadHttps;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Component
class ReportAudit {
    private final LoadBalancerClient discovery;
    private final RestClient audit;

    ReportAudit(LoadBalancerClient discovery, SslBundles bundles) {
        this.discovery = discovery;
        audit = WorkloadHttps.client(bundles.getBundle("reportingaudit").createSslContext());
    }

    void acknowledge(ReportingAuditEvent event, Jwt actor) {
        try {
            var response = audit.post().uri(WorkloadHttps.address(discovery, "audit-service", ReportingAuditEvent.PATH))
                    .headers(headers -> headers.setBearerAuth(actor.getTokenValue()))
                    .contentType(MediaType.APPLICATION_JSON).body(event).retrieve().toBodilessEntity();
            if (response.getStatusCode() == HttpStatus.NO_CONTENT) return;
        } catch (RestClientException unavailable) {
            throw auditUnavailable();
        }
        throw auditUnavailable();
    }

    private static ResponseStatusException auditUnavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Report audit could not be recorded");
    }
}
