package org.dialycore.reporting;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.dialycore.security.ReportingAuditEvent;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
class PatientReports {
    private final ReportSources owners;
    private final ReportAudit audit;
    private final JsonMapper json;

    PatientReports(ReportSources owners, ReportAudit audit, JsonMapper json) {
        this.owners = owners;
        this.audit = audit;
        this.json = json;
    }

    Report generate(UUID patient, int limit, int offset, Jwt actor, ReportingAuditEvent.Action action) {
        verifyPatient(patient, actor);
        var sections = new LinkedHashMap<String, Section>();
        for (var source : Source.values()) {
            sections.put(source.key, section(source, patient, limit, offset, actor));
        }
        sections.put("medicationAdministrations", Section.missing("NOT_IMPLEMENTED"));
        sections.put("transfusionRecords", Section.missing("NOT_IMPLEMENTED"));
        sections.put("dialysisAdequacy", Section.missing("NOT_IMPLEMENTED"));
        UUID reportId = UUID.randomUUID();
        audit.acknowledge(new ReportingAuditEvent(reportId, ReportingAuditEvent.Kind.PATIENT, action, patient), actor);
        return new Report(reportId, patient, Instant.now(), limit, offset, sections);
    }

    History history(UUID patient, String section, UUID parent, UUID version, int limit, int offset, Jwt actor) {
        verifyPatient(patient, actor);
        Detail type;
        try {
            type = Detail.valueOf(section.replace('-', '_').toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown report history section");
        }
        if (version != null && type != Detail.CULTURE_REPORTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A version is supported only for culture report detail");
        }
        Section data;
        try {
            String base = type.source.path + "/" + parent;
            var reference = owners.read(type.source.service, base, Map.of(), actor);
            requireId(reference, type.source.id, parent);
            if (!hasId(reference, "patientId", patient)) {
                throw new ReportSources.Failure(HttpStatus.NOT_FOUND);
            }
            String path = base + "/" + type.suffix;
            if (version == null) {
                var sourceRows = owners.read(type.source.service, path, page(limit, offset), actor);
                var rows = projectPage(sourceRows, type.parentId, parent, limit, type.fields);
                data = available(rows, limit, offset, sourceRows.size());
            } else {
                var details = owners.read(type.source.service, path + "/" + version, Map.of(), actor);
                var report = details.path("report");
                requireId(report, "cultureId", parent);
                requireId(report, "versionId", version);
                var row = fields(report, type.fields);
                var entries = json.createArrayNode();
                projectPage(details.path("susceptibilities"), "reportVersionId", version, 100,
                        "susceptibilityId antimicrobialName interpretation micValue").forEach(entries::add);
                row.set("susceptibilities", entries);
                data = available(List.of(row), 1, 0, 0);
            }
        } catch (ReportSources.Failure failed) {
            throw new ResponseStatusException(failed.status(), "Report history could not be read");
        }
        UUID reportId = UUID.randomUUID();
        audit.acknowledge(new ReportingAuditEvent(reportId, ReportingAuditEvent.Kind.PATIENT,
                ReportingAuditEvent.Action.GENERATE, patient), actor);
        return new History(reportId, patient, Instant.now(), data);
    }

    private void verifyPatient(UUID patient, Jwt actor) {
        try {
            var reference = owners.read("patient-service", "/api/patients/" + patient, Map.of(), actor);
            requireId(reference, "patientId", patient);
        } catch (ReportSources.Failure failed) {
            throw new ResponseStatusException(failed.status(), "Patient access could not be verified");
        }
    }

    private Section section(Source source, UUID patient, int limit, int offset, Jwt actor) {
        try {
            var input = owners.read(source.service, source.path,
                    Map.of("patientId", patient, "limit", limit, "offset", offset), actor);
            var records = projectPage(input, "patientId", patient, limit, source.fields);
            if (source == Source.TREATMENTS) {
                records = new ArrayList<>();
                for (var item : input) {
                    if ("DRAFT".equals(item.path("state").asString(""))) continue;
                    var report = fields(item, source.fields);
                    report.set("measurements", fields(item.path("measurements"),
                            "weightBeforeKg weightAfterKg targetWeightKg bpBeforeSys bpBeforeDia bpAfterSys bpAfterDia "
                                    + "medicationDuringDialysis bloodTransfusion bloodTransfusionAmount bloodTransfusionUnitType"));
                    records.add(report);
                }
            }
            return available(records, limit, offset, input.size());
        } catch (ReportSources.Failure failure) {
            return Section.missing(failure.status() == HttpStatus.FORBIDDEN ? "FORBIDDEN" : "UNAVAILABLE");
        }
    }

    private List<JsonNode> projectPage(JsonNode input, String owner, UUID expected, int limit, String projection) {
        if (!input.isArray() || input.size() > limit) throw new ReportSources.Failure(HttpStatus.SERVICE_UNAVAILABLE);
        var rows = new ArrayList<JsonNode>();
        for (var item : input) {
            requireId(item, owner, expected);
            rows.add(fields(item, projection));
        }
        return rows;
    }

    private ObjectNode fields(JsonNode node, String projection) {
        var row = json.createObjectNode();
        for (String field : projection.split(" ")) {
            var value = node.get(field);
            if (value != null && value.isValueNode()) row.set(field, value);
        }
        return row;
    }

    private static void requireId(JsonNode node, String key, UUID expected) {
        if (!hasId(node, key, expected)) throw new ReportSources.Failure(HttpStatus.SERVICE_UNAVAILABLE);
    }

    private static boolean hasId(JsonNode node, String key, UUID expected) {
        return node.isObject() && expected.toString().equals(node.path(key).asString(""));
    }

    private static Map<String, Integer> page(int limit, int offset) {
        return Map.of("limit", limit, "offset", offset);
    }

    private static Section available(List<JsonNode> rows, int limit, int offset, int sourceRows) {
        return new Section("AVAILABLE", rows, sourceRows == limit ? offset + limit : null);
    }

    record Section(String status, List<JsonNode> records, Integer nextOffset) {
        static Section missing(String status) {
            return new Section(status, null, null);
        }
    }
    record Report(UUID reportId, UUID patientId, Instant generatedAt, int limit, int offset, Map<String, Section> sections) {}
    record History(UUID reportId, UUID patientId, Instant generatedAt, Section section) {}

    private enum Source {
        TREATMENTS("treatments", "treatment-service", "/api/treatment-sheets", "sessionId",
                "sessionId state startedAt endedAt signedAt scheduleOccurrenceId vascularAccessId"),
        APPOINTMENTS("appointments", "scheduling-service", "/api/schedule-occurrences", "occurrenceId",
                "occurrenceId appointmentDate period status roomId"),
        MEDICATIONS("prescribedMedications", "orders-service", "/api/medication-orders", "orderId",
                "orderId drugNameSnapshot prescribedDose doseUnit administrationRoute frequency datePrescribed courseStatus"),
        LAB("investigations", "laboratory-service", "/api/lab-investigations", "investigationId",
                "investigationId testCode testName specimen collectedAt laboratoryName"),
        SEROLOGY("serology", "laboratory-service", "/api/viral-serologies", "serologyId",
                "serologyId testMarker collectedAt laboratoryName"),
        CULTURES("cultures", "laboratory-service", "/api/lab-cultures", "cultureId",
                "cultureId sessionId specimen collectedAt laboratoryName"),
        VASCULAR("vascularAccess", "treatment-service", "/api/vascular-accesses", "accessId",
                "accessId accessType site side isPrimary establishedDate endedDate");

        final String key, service, path, id, fields;
        Source(String key, String service, String path, String id, String fields) {
            this.key = key;
            this.service = service;
            this.path = path;
            this.id = id;
            this.fields = fields;
        }
    }

    private enum Detail {
        LAB_RESULTS(Source.LAB, "results", "investigationId",
                "versionId versionNumber numericResult qualitativeResult unit resultStatus reportedAt"),
        SEROLOGY_RESULTS(Source.SEROLOGY, "results", "serologyId",
                "versionId versionNumber result reportedAt"),
        CULTURE_REPORTS(Source.CULTURES, "reports", "cultureId",
                "versionId versionNumber reportStatus cultureResult organism reportedAt"),
        COMPLICATIONS(Source.TREATMENTS, "complications", "sessionId",
                "complicationId complicationType severity outcome occurredAt"),
        INTERVENTIONS(Source.TREATMENTS, "interventions", "sessionId",
                "interventionId complicationId interventionType description patientResponse performedAt");

        final Source source;
        final String suffix, parentId, fields;
        Detail(Source source, String suffix, String parentId, String fields) {
            this.source = source;
            this.suffix = suffix;
            this.parentId = parentId;
            this.fields = fields;
        }
    }
}
