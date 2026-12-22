package org.dialycore.audit;

import static org.dialycore.security.TreatmentWorkload.CURRENT_PATH;
import static org.dialycore.security.TreatmentWorkload.confirmationThumbprint;
import static org.dialycore.security.TreatmentWorkload.presentedCertificate;

import jakarta.servlet.http.HttpServletRequest;
import org.dialycore.security.WorkloadHttps;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Component
class AuditWorkloadAccess {
    private final LoadBalancerClient discovery;
    private final RestClient identity;

    AuditWorkloadAccess(LoadBalancerClient discovery, SslBundles ssl) {
        this.discovery = discovery;
        this.identity = WorkloadHttps.client(ssl.getBundle("auditidentity").createSslContext());
    }

    void verify(Jwt token, HttpServletRequest request) {
        var certificate = presentedCertificate(request);
        if (certificate.isEmpty() || !certificate.equals(confirmationThumbprint(token))) throw denied();
        try {
            var result = identity.get().uri(WorkloadHttps.address(discovery, "identity-service", CURRENT_PATH))
                    .headers(headers -> headers.setBearerAuth(token.getTokenValue())).retrieve().toBodilessEntity();
            if (result.getStatusCode() != HttpStatus.NO_CONTENT) throw unavailable();
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden rejected) {
            throw denied();
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private static ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Audit workload credential is unavailable");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Audit workload verification is unavailable");
    }
}
