package org.dialycore.security;

import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("dialycore.workload.tls.port")
public class WorkloadTlsServer {
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> workloadTlsConnector(
            @Value("${dialycore.workload.tls.port}") int port,
            @Value("${dialycore.workload.tls.certificate}") String certificate,
            @Value("${dialycore.workload.tls.key}") String key,
            @Value("${dialycore.workload.tls.client-trust-store}") String clientTrustStore) {
        return server -> {
            var connector = new Connector(Http11NioProtocol.class.getName());
            connector.setPort(port);
            connector.setScheme("https");
            connector.setSecure(true);
            var protocol = (Http11NioProtocol) connector.getProtocolHandler();
            protocol.setSSLEnabled(true);

            var host = new SSLHostConfig();
            host.setProtocols("TLSv1.3,TLSv1.2");
            // Introspection uses a server-authenticated connection; issuance and lookup require a peer cert.
            host.setCertificateVerification("optional");
            host.setTruststoreFile(clientTrustStore);
            host.setTruststoreType("PKCS12");
            host.setTruststorePassword("changeit"); // The trust store contains public CA certificates only.
            var material = new SSLHostConfigCertificate(host, SSLHostConfigCertificate.Type.RSA);
            material.setCertificateFile(certificate);
            material.setCertificateKeyFile(key);
            host.addCertificate(material);
            protocol.addSslHostConfig(host);
            server.addAdditionalConnectors(connector);
        };
    }
}
