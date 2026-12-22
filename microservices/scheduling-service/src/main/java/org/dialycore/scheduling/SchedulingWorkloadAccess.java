package org.dialycore.scheduling;

import static org.dialycore.security.TreatmentWorkload.*;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.http.HttpClient;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
class SchedulingWorkloadAccess {
    private final LoadBalancerClient discovery;
    private final RestClient identity;

    SchedulingWorkloadAccess(LoadBalancerClient discovery, @Value("${dialycore.workload.tls.port:0}") int port,
            @Value("${dialycore.workload.identity-trust-store:file:./workload-trust.p12}") Resource trustStore)
            throws GeneralSecurityException, IOException {
        this.discovery = discovery;
        this.identity = port == 0 ? null : httpsClient(trustStore);
    }

    void verify(Jwt token, HttpServletRequest request) {
        var client = presentedCertificate(request);
        if (client.isEmpty() || !client.equals(confirmationThumbprint(token))) throw denied();
        if (identity == null) throw unavailable();
        var instance = discovery.choose("identity-service");
        if (instance == null) throw unavailable();
        int port;
        try {
            port = Integer.parseInt(instance.getMetadata().get("workload-tls-port"));
            if (port < 1 || port > 65535) throw unavailable();
        } catch (NumberFormatException exception) {
            throw unavailable();
        }
        var target = UriComponentsBuilder.newInstance().scheme("https").host(instance.getHost()).port(port)
                .path(CURRENT_PATH).build().toUri();
        try {
            var result = identity.get().uri(target).headers(http -> http.setBearerAuth(token.getTokenValue()))
                    .retrieve().toBodilessEntity();
            if (result.getStatusCode() != HttpStatus.NO_CONTENT) throw unavailable();
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden exception) {
            throw denied();
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static RestClient httpsClient(Resource trustStore) throws GeneralSecurityException, IOException {
        var trust = KeyStore.getInstance("PKCS12");
        try (var input = trustStore.getInputStream()) {
            trust.load(input, "changeit".toCharArray());
        }
        var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, managers.getTrustManagers(), null);
        var http = HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(2)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().requestFactory(requests).build();
    }

    private static ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Treatment workload credential is unavailable");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Workload credential verification is unavailable");
    }
}
