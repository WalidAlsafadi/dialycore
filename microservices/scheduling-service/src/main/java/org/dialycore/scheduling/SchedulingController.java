package org.dialycore.scheduling;

import static org.dialycore.scheduling.ScheduleModels.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SchedulingController {
    private static final String KEY = "Idempotency-Key";
    private final ScheduleResources resources;
    private final ScheduleOccurrences occurrences;
    private final RecurringSchedules schedules;
    private final SchedulingWrites writes;
    private final SchedulingWorkloadAccess workload;

    SchedulingController(ScheduleResources resources, ScheduleOccurrences occurrences, RecurringSchedules schedules,
                         SchedulingWrites writes, SchedulingWorkloadAccess workload) {
        this.resources = resources;
        this.occurrences = occurrences;
        this.schedules = schedules;
        this.writes = writes;
        this.workload = workload;
    }

    @PostMapping("/api/schedule-rooms")
    ResponseEntity<Room> room(@RequestBody @Valid RoomInput body, @RequestHeader(KEY) UUID key, JwtAuthenticationToken actor) {
        return created(resources.create(body, key, actor));
    }

    @GetMapping("/api/schedule-rooms/{id}")
    Room room(@PathVariable UUID id) {
        return resources.room(id);
    }

    @GetMapping("/api/schedule-rooms")
    List<Room> rooms(@RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
                     @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return resources.rooms(limit, offset);
    }

    @PostMapping("/api/schedule-rooms/{id}/capacity-overrides")
    ResponseEntity<CapacityOverride> override(@PathVariable UUID id, @RequestBody @Valid OverrideInput body,
            @RequestHeader(KEY) UUID key, JwtAuthenticationToken actor) {
        return created(resources.override(id, body, key, actor));
    }

    @GetMapping("/api/schedule-rooms/{id}/capacity-overrides")
    List<CapacityOverride> overrides(@PathVariable UUID id, @RequestParam LocalDate date) {
        return resources.overrides(id, date);
    }

    @PostMapping("/api/recurring-schedules")
    ResponseEntity<RecurrenceView> schedule(@RequestBody @Valid ScheduleInput body,
            @RequestHeader(KEY) UUID key, JwtAuthenticationToken actor) {
        return created(schedules.create(body, key, actor));
    }

    @GetMapping("/api/recurring-schedules/{id}")
    RecurrenceView schedule(@PathVariable UUID id, JwtAuthenticationToken actor) {
        var result = schedules.get(id);
        recordRead("RECURRING_SCHEDULE", id, result.schedule().patientId(), actor);
        return result;
    }

    @GetMapping("/api/recurring-schedules")
    List<Recurrence> schedules(@RequestParam UUID patientId,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset, JwtAuthenticationToken actor) {
        var result = schedules.history(patientId, limit, offset);
        recordRead("PATIENT_SCHEDULE_HISTORY", patientId, patientId, actor);
        return result;
    }

    @PostMapping("/api/schedule-occurrences")
    ResponseEntity<Occurrence> occurrence(@RequestBody @Valid OccurrenceInput body,
            @RequestHeader(KEY) UUID key, JwtAuthenticationToken actor) {
        return created(occurrences.book(body, key, actor));
    }

    @GetMapping("/api/schedule-occurrences/{id}")
    Occurrence occurrence(@PathVariable UUID id, JwtAuthenticationToken actor) {
        var result = occurrences.get(id);
        recordRead("SCHEDULE_OCCURRENCE", id, result.patientId(), actor);
        return result;
    }

    @GetMapping("/api/schedule-occurrences")
    List<Occurrence> occurrences(@RequestParam UUID patientId,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset, JwtAuthenticationToken actor) {
        var result = occurrences.forPatient(patientId, limit, offset);
        recordRead("PATIENT_APPOINTMENT_HISTORY", patientId, patientId, actor);
        return result;
    }

    @GetMapping("/api/schedule-day")
    List<Occurrence> day(@RequestParam LocalDate date, JwtAuthenticationToken actor) {
        var result = occurrences.forDate(date);
        result.forEach(entry -> recordRead("DAY_SCHEDULE", entry.occurrenceId(), entry.patientId(), actor));
        return result;
    }

    @PatchMapping("/api/schedule-occurrences/{id}/status")
    Occurrence status(@PathVariable UUID id, @RequestBody @Valid StatusInput body,
                      @RequestHeader(KEY) UUID key, JwtAuthenticationToken actor) {
        return occurrences.outcome(id, body, key, actor);
    }

    @PostMapping("/api/schedule-exceptions")
    ResponseEntity<ExceptionRecord> reschedule(@RequestBody @Valid RescheduleInput body,
            @RequestHeader(KEY) UUID key, JwtAuthenticationToken actor) {
        return created(occurrences.reschedule(body, key, actor));
    }

    @GetMapping("/api/schedule-exceptions/{id}")
    ExceptionRecord exception(@PathVariable UUID id, JwtAuthenticationToken actor) {
        var result = occurrences.exception(id);
        recordRead("SCHEDULE_EXCEPTION", id, occurrences.get(result.occurrenceId()).patientId(), actor);
        return result;
    }

    @GetMapping("/api/schedule-exceptions")
    List<ExceptionRecord> exceptions(@RequestParam UUID occurrenceId, JwtAuthenticationToken actor) {
        var original = occurrences.get(occurrenceId);
        var result = occurrences.exceptionsFor(occurrenceId);
        recordRead("OCCURRENCE_EXCEPTION_HISTORY", occurrenceId, original.patientId(), actor);
        return result;
    }

    @GetMapping(SchedulingWorkloadSecurity.LOOKUP + "/{id}")
    OccurrenceReference lookup(@PathVariable UUID id, @AuthenticationPrincipal Jwt token, HttpServletRequest request) {
        workload.verify(token, request);
        var occurrence = occurrences.get(id);
        writes.auditWorkloadLookup(id, occurrence.patientId(), token.getSubject());
        return new OccurrenceReference(id, occurrence.patientId(), occurrence.appointmentDate(),
                occurrence.period(), occurrence.status());
    }

    private void recordRead(String entity, UUID id, UUID patientId, JwtAuthenticationToken actor) {
        writes.audit("SCHEDULING_RECORD_READ", entity, id, patientId, actor, UUID.randomUUID());
    }

    private static <T> ResponseEntity<T> created(T result) {
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    record OccurrenceReference(UUID occurrenceId, UUID patientId, LocalDate appointmentDate, String period, String status) {}
}
