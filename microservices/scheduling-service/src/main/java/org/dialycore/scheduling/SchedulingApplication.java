package org.dialycore.scheduling;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import org.dialycore.security.StaffApiSecurity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@SpringBootApplication
@Import(StaffApiSecurity.class)
public class SchedulingApplication {
    public static void main(String[] args) {
        SpringApplication.run(SchedulingApplication.class, args);
    }

    @Bean
    Clock schedulingClock(@Value("${dialycore.scheduling.zone:UTC}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }

    @Bean
    RestClient patientRestClient() {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(2));
        requests.setReadTimeout(Duration.ofSeconds(3));
        return RestClient.builder().requestFactory(requests).build();
    }
}
