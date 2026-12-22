package org.dialycore.security;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

public final class WorkloadHttps {
    private WorkloadHttps() {}

    public static RestClient client(SSLContext tls) {
        var http = HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().requestFactory(requests).build();
    }

    public static URI address(LoadBalancerClient discovery, String service, String path) {
        var instance = discovery.choose(service);
        if (instance != null) {
            try {
                int port = Integer.parseInt(instance.getMetadata().get("workload-tls-port"));
                if (port > 0 && port <= 65535) {
                    return UriComponentsBuilder.newInstance().scheme("https").host(instance.getHost()).port(port)
                            .path(path).build().toUri();
                }
            } catch (IllegalArgumentException invalidMetadata) {
                throw new RestClientException("Invalid workload discovery metadata", invalidMetadata);
            }
        }
        throw new RestClientException("Workload endpoint unavailable");
    }
}
