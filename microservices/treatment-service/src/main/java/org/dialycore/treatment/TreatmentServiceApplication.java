package org.dialycore.treatment;

import org.dialycore.security.StaffApiSecurity;
import org.springframework.context.annotation.Import;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@Import(StaffApiSecurity.class)
public class TreatmentServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(TreatmentServiceApplication.class, args);
    }
}
