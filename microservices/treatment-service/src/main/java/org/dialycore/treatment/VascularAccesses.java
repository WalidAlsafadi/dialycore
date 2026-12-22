package org.dialycore.treatment;

import static org.dialycore.treatment.TreatmentAudit.actorId;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class VascularAccesses {
    private final JdbcClient db;
    private final TreatmentAudit audit;

    VascularAccesses(JdbcClient db, TreatmentAudit audit) {
        this.db = db;
        this.audit = audit;
    }

    @Transactional
    VascularAccess register(VascularAccess.Create input, JwtAuthenticationToken actor, UUID key, UUID request) {
        lockPatient(input.patientId());
        UUID id = UUID.randomUUID();
        int reserved = db.sql("""
                INSERT INTO vascular_access_registration (actor_id, request_key, access_id, requested_primary)
                VALUES (:actor, :key, :id, :primary) ON CONFLICT DO NOTHING
                """).param("actor", actorId(actor)).param("key", key).param("id", id).param("primary", input.primaryRequested()).update();
        if (reserved == 0) {
            return db.sql("""
                    SELECT v.* FROM vascular_access_registration r JOIN vascular_access v USING (access_id)
                    WHERE r.actor_id = :actor AND r.request_key = :key AND r.requested_primary = :primary
                      AND v.patient_id = :patient AND v.access_type = :type AND v.site = :site
                      AND v.side = :side AND v.established_date = :established
                    """).param("actor", actorId(actor)).param("key", key).param("primary", input.primaryRequested())
                    .param("patient", input.patientId()).param("type", input.accessType().strip())
                    .param("site", input.site().strip()).param("side", input.side().strip())
                    .param("established", input.establishedDate()).query(VascularAccess.class).optional().orElseThrow(() ->
                            new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key was already used for different request data"));
        }
        VascularAccess access;
        try {
            access = db.sql("""
                    INSERT INTO vascular_access (access_id, patient_id, access_type, site, side, is_primary,
                        established_date, approved_by_user_id, created_by_user_id, updated_by_user_id)
                    VALUES (:id, :patient, :type, :site, :side, :primary, :established, :actor, :actor, :actor) RETURNING *
                    """).param("id", id).param("patient", input.patientId()).param("type", input.accessType().strip())
                    .param("site", input.site().strip()).param("side", input.side().strip()).param("primary", input.primaryRequested())
                    .param("established", input.establishedDate()).param("actor", actorId(actor)).query(VascularAccess.class).single();
        } catch (DuplicateKeyException failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Patient already has a current primary vascular access");
        }
        audit.access("VASCULAR_ACCESS_REGISTERED", input.patientId(), id, actor, request);
        return access;
    }

    VascularAccess get(UUID id) {
        return db.sql("SELECT * FROM vascular_access WHERE access_id = :id").param("id", id)
                .query(VascularAccess.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Vascular access not found"));
    }

    VascularAccess read(UUID id, JwtAuthenticationToken actor, UUID request) {
        var access = get(id);
        audit.access("VASCULAR_ACCESS_READ", access.patientId(), id, actor, request);
        return access;
    }

    List<VascularAccess> list(UUID patient, int limit, int offset, JwtAuthenticationToken actor, UUID request) {
        var accesses = db.sql("""
                SELECT * FROM vascular_access WHERE patient_id = :patient
                ORDER BY (ended_date IS NULL) DESC, is_primary DESC, established_date DESC, access_id
                LIMIT :limit OFFSET :offset
                """).param("patient", patient).param("limit", limit).param("offset", offset).query(VascularAccess.class).list();
        audit.access("VASCULAR_ACCESS_HISTORY_READ", patient, null, actor, request);
        return accesses;
    }

    VascularAccess primary(UUID patient, JwtAuthenticationToken actor, UUID request) {
        var access = db.sql("""
                SELECT * FROM vascular_access WHERE patient_id = :patient AND is_primary AND ended_date IS NULL
                """).param("patient", patient).query(VascularAccess.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient has no current primary access"));
        audit.access("VASCULAR_ACCESS_READ", patient, access.accessId(), actor, request);
        return access;
    }

    @Transactional
    VascularAccess end(UUID id, LocalDate date, JwtAuthenticationToken actor, UUID request) {
        lockPatient(get(id).patientId());
        var current = get(id);
        if (date.equals(current.endedDate())) return current;
        if (current.endedDate() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Changing an existing end date requires a correction workflow");
        }
        if (date.isBefore(current.establishedDate())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "End date precedes the establishment date");
        }
        var access = db.sql("""
                UPDATE vascular_access SET ended_date = :ended, updated_by_user_id = :actor, updated_at = CURRENT_TIMESTAMP
                WHERE access_id = :id RETURNING *
                """).param("id", id).param("ended", date).param("actor", actorId(actor)).query(VascularAccess.class).single();
        audit.access("VASCULAR_ACCESS_ENDED", access.patientId(), id, actor, request);
        return access;
    }

    @Transactional
    VascularAccess selectPrimary(UUID id, UUID patient, JwtAuthenticationToken actor, UUID request) {
        lockPatient(patient);
        var access = get(id);
        access.requireUsable(patient, LocalDate.now());
        if (access.isPrimary()) return access;

        var previous = db.sql("""
                UPDATE vascular_access SET is_primary = false, updated_by_user_id = :actor, updated_at = CURRENT_TIMESTAMP
                WHERE patient_id = :patient AND is_primary AND ended_date IS NULL RETURNING access_id
                """).param("patient", patient).param("actor", actorId(actor)).query(UUID.class).optional();
        var selected = db.sql("""
                UPDATE vascular_access SET is_primary = true, updated_by_user_id = :actor, updated_at = CURRENT_TIMESTAMP
                WHERE access_id = :id RETURNING *
                """).param("id", id).param("actor", actorId(actor)).query(VascularAccess.class).single();
        previous.ifPresent(prior -> audit.access("VASCULAR_ACCESS_PRIMARY_CLEARED", patient, prior, actor, request));
        audit.access("VASCULAR_ACCESS_PRIMARY_SELECTED", patient, id, actor, request);
        return selected;
    }

    VascularAccess verifyForTreatment(UUID id, UUID patient, LocalDate date) {
        var access = db.sql("SELECT * FROM vascular_access WHERE access_id = :id FOR SHARE").param("id", id)
                .query(VascularAccess.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Vascular access does not exist"));
        access.requireUsable(patient, date);
        return access;
    }

    private void lockPatient(UUID patient) {
        // Serializes the complete primary change even if the patient currently has no access rows.
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(CAST(:patient AS text), 0))").param("patient", patient)
                .query((row, index) -> true).single();
    }
}
