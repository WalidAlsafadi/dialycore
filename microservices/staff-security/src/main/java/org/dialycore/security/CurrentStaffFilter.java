package org.dialycore.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

public final class CurrentStaffFilter extends OncePerRequestFilter {
    private final RestClient identities;
    private final LoadBalancerClient discovery;

    public CurrentStaffFilter(LoadBalancerClient discovery) {
        this.discovery = discovery;
        var request = new SimpleClientHttpRequestFactory();
        request.setConnectTimeout(Duration.ofSeconds(2));
        request.setReadTimeout(Duration.ofSeconds(3));
        this.identities = RestClient.builder().requestFactory(request).build();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var context = SecurityContextHolder.getContext();
        if (!(context.getAuthentication() instanceof JwtAuthenticationToken authentication)) {
            chain.doFilter(request, response);
            return;
        }

        ServiceInstance identity = discovery.choose("identity-service");
        if (identity == null) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            return;
        }

        var token = authentication.getToken();
        Profile profile;
        try {
            profile = identities.get().uri(identity.getUri().resolve("/api/identity/me"))
                    .headers(headers -> headers.setBearerAuth(token.getTokenValue()))
                    .retrieve().body(Profile.class);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden exception) {
            response.setHeader("WWW-Authenticate", "Bearer");
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            return;
        } catch (RestClientException exception) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            return;
        }

        if (profile == null || profile.staffId() == null || profile.sessionId() == null
                || profile.permissions() == null || profile.roles() == null
                || profile.displayName() == null || profile.displayName().isBlank()
                || !profile.staffId().toString().equals(token.getSubject())
                || !profile.sessionId().toString().equals(token.getClaimAsString("sid"))) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            return;
        }
        var authorities = Stream.concat(profile.permissions().stream(), profile.roles().stream().map(role -> "ROLE_" + role))
                .map(SimpleGrantedAuthority::new).toList();
        context.setAuthentication(new JwtAuthenticationToken(token, authorities, profile.displayName()));
        chain.doFilter(request, response);
    }

    record Profile(UUID staffId, UUID sessionId, String displayName, List<String> roles, List<String> permissions) {}
}
