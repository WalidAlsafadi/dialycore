package org.dialycore.security;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ReportingAuditEvent(@NotNull UUID reportId, @NotNull Kind kind, @NotNull Action action, UUID patientId) {
    public static final String PATH = "/internal/audit/reporting";

    @AssertTrue
    @JsonIgnore
    public boolean isValidScope() {
        return kind == Kind.PATIENT ? patientId != null : patientId == null;
    }

    public enum Kind { PATIENT, UNIT }
    public enum Action { GENERATE, PRINT }
}
