package org.dialycore.identity;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

class StaffDirectoryTest {
    private final JdbcClient db = mock(JdbcClient.class);
    private final StaffSessions sessions = mock(StaffSessions.class);
    private final StaffDirectory directory =
            new StaffDirectory(db, mock(IdentityRepository.class), sessions, Clock.systemUTC(),
                    mock(org.springframework.security.crypto.password.PasswordEncoder.class));
    private final Jwt access = mock(Jwt.class);
    private final UUID self = UUID.randomUUID();

    private void signedInWith(String... permissions) {
        when(sessions.current(access)).thenReturn(new StaffSessions.Profile(self, UUID.randomUUID(), "Synthetic Admin",
                List.of("SYSTEM_ADMIN"), List.of(permissions), false));
    }

    @Test
    void requiresTheLiveManagementPermission() {
        signedInWith("patient.read");
        assertThatThrownBy(() -> directory.staff(access)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");
        assertThatThrownBy(() -> directory.setPermission(access, UUID.randomUUID(), "audit.read",
                StaffDirectory.Effect.ALLOW, "Synthetic")).hasMessageContaining("403");
        verifyNoInteractions(db);
    }

    @Test
    void refusesAnyChangeToTheAdministratorsOwnAccount() {
        signedInWith(StaffDirectory.MANAGE);
        assertThatThrownBy(() -> directory.setPermission(access, self, "audit.read", StaffDirectory.Effect.ALLOW,
                "Synthetic")).hasMessageContaining("own account");
        assertThatThrownBy(() -> directory.setActive(access, self, false, "Synthetic")).hasMessageContaining("own account");
        verifyNoInteractions(db);
    }
}
