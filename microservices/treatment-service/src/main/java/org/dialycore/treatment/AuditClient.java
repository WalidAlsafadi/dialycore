package org.dialycore.treatment;

import org.dialycore.security.TreatmentAuditEvent;
import org.dialycore.security.TreatmentWorkload;
import org.dialycore.security.WorkloadHttps;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
@ConditionalOnProperty(name = "dialycore.audit.delivery-enabled", havingValue = "true")
class AuditClient {
    private final RestClient https;
    private final LoadBalancerClient discovery;

    AuditClient(LoadBalancerClient discovery, SslBundles ssl) {
        this.discovery = discovery;
        this.https = WorkloadHttps.client(ssl.getBundle("treatmentaudit").createSslContext());
    }

    void publish(TreatmentAuditEvent event) {
        var destination = WorkloadHttps.address(discovery, "audit-service", TreatmentAuditEvent.PATH);
        var token = https.post().uri(WorkloadHttps.address(discovery, "identity-service", TreatmentWorkload.AUDIT_TOKEN_PATH))
                .retrieve().body(Token.class);
        if (token == null || token.accessToken() == null || token.accessToken().isBlank()) {
            throw new RestClientException("Audit workload token unavailable");
        }
        var receipt = https.post().uri(destination).headers(headers -> headers.setBearerAuth(token.accessToken()))
                .contentType(MediaType.APPLICATION_JSON).body(event).retrieve().toEntity(TreatmentAuditEvent.Acknowledgment.class);
        if ((receipt.getStatusCode() != HttpStatus.CREATED && receipt.getStatusCode() != HttpStatus.OK)
                || receipt.getBody() == null || !event.eventId().equals(receipt.getBody().eventId())) {
            throw new RestClientException("Missing central audit acknowledgment");
        }
    }

    private record Token(String accessToken) {}
}
