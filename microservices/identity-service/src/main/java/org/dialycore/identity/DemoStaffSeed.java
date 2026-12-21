package org.dialycore.identity;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;

@Configuration(proxyBeanMethods = false)
@Profile("synthetic-staff")
class DemoStaffSeed {
    @Bean
    ApplicationRunner demoAccounts(IdentityRepository store, PasswordEncoder encoder, Environment env) {
        return args -> {
            seed(store, encoder, env, "demo-nurse", "Demo Nurse", "NURSE", "DEMO_NURSE_PASSWORD");
            seed(store, encoder, env, "demo-physician", "Demo Physician", "PHYSICIAN", "DEMO_PHYSICIAN_PASSWORD");
            seed(store, encoder, env, "demo-admin", "Demo Administrator", "SYSTEM_ADMIN", "DEMO_ADMIN_PASSWORD");
        };
    }

    private static void seed(IdentityRepository store, PasswordEncoder encoder, Environment env,
                             String username, String name, String role, String variable) {
        if (store.accountByUsername(username).isPresent()) {
            return;
        }
        String password = env.getRequiredProperty(variable);
        if (password.isBlank() || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException(variable + " must contain 12 to 72 bytes of synthetic credentials");
        }
        store.seed(username, encoder.encode(password), name, role);
    }
}
