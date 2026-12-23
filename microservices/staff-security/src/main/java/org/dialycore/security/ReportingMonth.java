package org.dialycore.security;

import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class ReportingMonth {
    private ReportingMonth() {}

    public static YearMonth parse(String value) {
        try {
            if (value.matches("[0-9]{4}-[0-9]{2}") && !value.startsWith("0000")) return YearMonth.parse(value);
        } catch (DateTimeParseException invalid) {
            // Report malformed months without passing date parsing details to the caller.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Month must be in YYYY-MM format");
    }
}
