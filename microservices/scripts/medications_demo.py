"""Verify catalog controls and medication courses using disposable Linux CI data."""

import os
import secrets
from uuid import UUID, uuid4

from orders_demo import new_patient, sql
from staff_demo import GATEWAY, call, check, login


MEDICATIONS = GATEWAY + "/api/medications"
VARIANTS = MEDICATIONS + "/variants"
ORDERS = GATEWAY + "/api/medication-orders"


def verify_course(nurse, physician, patient, variant, variant25, suffix):
    order = {
        "patientId": str(patient), "variantId": str(variant), "prescribedDose": 40,
        "doseUnit": "mg", "administrationRoute": "Synthetic route", "frequency": "Synthetic schedule",
        "datePrescribed": "2026-12-22",
    }
    call(ORDERS, body=order, key=uuid4(), token=nurse, expected=403)
    call(ORDERS, body={**order, "variantId": None}, key=uuid4(), token=physician, expected=400)
    call(ORDERS, body={**order, "variantId": str(UUID(int=0))}, key=uuid4(), token=physician, expected=422)
    key = uuid4()
    first = call(ORDERS, body=order, key=key, token=physician, expected=201)
    first_id = UUID(first["orderId"])
    check(first["strengthValueSnapshot"] == 20 and first["prescribedDose"] == 40 and first["unitsPerDose"] is None,
          "Product strength, prescribed dose, or unprovided units were conflated")
    check(call(ORDERS, body=order, key=key, token=physician, expected=201)["orderId"] == str(first_id),
          "Medication retry duplicated the course")
    call(ORDERS, body={**order, "variantId": str(variant25)}, key=key, token=physician, expected=409)
    renewed = call(ORDERS, body=order, key=uuid4(), token=physician, expected=201)
    check(renewed["orderId"] != str(first_id), "A new course reused an existing medication order")
    replacement = call(ORDERS, body={**order, "variantId": str(variant25)}, key=uuid4(), token=physician, expected=201)
    substitutions = ORDERS + f"/{first_id}/substitutions"
    replacement_request = {"replacementOrderId": replacement["orderId"], "reason": "Synthetic substitution"}
    call(substitutions, body=replacement_request, token=nurse, key=uuid4(), expected=403)
    call(substitutions, body={**replacement_request, "replacementOrderId": str(first_id)},
         token=physician, key=uuid4(), expected=422)
    substitute_key = uuid4()
    link = call(substitutions, body=replacement_request, token=physician, key=substitute_key, expected=201)
    check(call(substitutions, body=replacement_request, token=physician, key=substitute_key, expected=201) == link
          and call(substitutions, token=nurse) == [link], "Substitution retry or history is incorrect")
    call(ORDERS + f"/{first_id}/discontinue", body={"reason": ""}, token=physician, expected=400)
    stopped = call(ORDERS + f"/{first_id}/discontinue", body={"reason": "Synthetic early stop"}, token=physician)
    check(stopped["courseStatus"] == "DISCONTINUED" and stopped["discontinuedByUserId"] == first["prescribedByUserId"],
          "Course discontinuation did not preserve reason and actor")
    call(ORDERS + f"/{first_id}/discontinue", body={"reason": "Different reason"}, token=physician, expected=409)
    call(VARIANTS + f"/{variant}/activation", body={"active": False}, token=physician)
    call(ORDERS, body=order, key=uuid4(), token=physician, expected=422)
    stored = call(ORDERS + f"/{first_id}", token=nurse)
    check(stored["drugNameSnapshot"] == "Synthetic Zinc " + suffix and stored["strengthValueSnapshot"] == 20,
          "Catalog deactivation changed the prescription history")
    check(len(call(ORDERS + f"?patientId={patient}", token=nurse)) == 3, "Medication course history has the wrong size")
    result = sql("orders-db", "dialycore_orders", f"""
        SELECT count(*),
               count(*) FILTER (WHERE event_type = 'MEDICATION_DISCONTINUED'),
               (SELECT attnotnull FROM pg_attribute
                   WHERE attrelid = 'medication_order'::regclass AND attname = 'variant_id'),
               EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conrelid = 'medication_order'::regclass
                     AND confrelid = 'medication_variant'::regclass AND contype = 'f')
        FROM outbox_event WHERE payload->>'entity_id' IN ('{first_id}', '{UUID(renewed["orderId"])}')
        """)
    check(result == "3|1|t|t", "Medication-order outbox or required variant relationship is missing")
    check(sql("orders-db", "dialycore_orders", f"""
        SELECT count(*) FROM outbox_event WHERE event_type = 'MEDICATION_SUBSTITUTION_AUTHORIZED'
           AND payload->>'entity_id' = '{UUID(link["substitutionId"])}'
        """) == "1", "Substitution did not write exactly one event")


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("The medication fixture requires disposable GitHub Actions databases.")
    nurse = login("NURSE")["accessToken"]
    physician = login("PHYSICIAN")["accessToken"]
    admin = login("ADMIN")["accessToken"]
    suffix = secrets.token_hex(4)
    product = {"genericName": "Synthetic Zinc " + suffix}
    call(MEDICATIONS, body=product, key=uuid4(), token=nurse, expected=403)
    call(MEDICATIONS, body=product, key=uuid4(), token=physician, expected=403)
    call(MEDICATIONS + "?includeInactive=true", token=nurse, expected=403)
    call(MEDICATIONS, token=admin, expected=403)

    # Explicit temporary fixture grants model distinct, designated catalog actors.
    sql("identity-db", "dialycore_identity", """
        INSERT INTO staff_permission_overrides (staff_id, permission_code, allowed)
        SELECT staff_id,
               CASE username WHEN 'demo-nurse' THEN 'orders.catalog.submit' ELSE 'orders.catalog.approve' END,
               TRUE
        FROM staff_accounts WHERE username IN ('demo-nurse', 'demo-physician')
        ON CONFLICT DO NOTHING
        """)
    patient = new_patient(nurse)
    created = call(MEDICATIONS, body=product, key=uuid4(), token=nurse, expected=201)
    parent = UUID(created["medicationId"])
    call(MEDICATIONS, body={"genericName": product["genericName"].upper()}, key=uuid4(), token=nurse, expected=409)
    variant_url = MEDICATIONS + f"/{parent}/variants"
    v20 = {"strengthValue": 20, "strengthUnit": "mg", "dosageForm": "tablet"}
    first = UUID(call(variant_url, body=v20, key=uuid4(), token=nurse, expected=201)["variantId"])
    second = UUID(call(variant_url, body={**v20, "strengthValue": 25}, key=uuid4(),
                       token=nurse, expected=201)["variantId"])
    call(variant_url, body={**v20, "dosageForm": "Tablet"}, key=uuid4(), token=nurse, expected=409)
    check(call(VARIANTS + "?search=" + suffix, token=nurse) == [], "Pending variant appeared in active results")
    call(VARIANTS + f"/{first}/activation", body={"active": True}, token=physician, expected=409)
    call(MEDICATIONS + f"/{parent}/activation", body={"active": True}, token=nurse, expected=403)
    call(MEDICATIONS + f"/{parent}/activation", body={"active": True}, token=physician)
    for variant_id in (first, second):
        call(VARIANTS + f"/{variant_id}/activation", body={"active": True}, token=physician)
    found = call(VARIANTS + "?search=" + suffix + "%2020%20mg%20tablet", token=physician)
    check(len(found) == 1 and found[0]["variantId"] == str(first), "Structured strength or formulation search failed")
    verify_course(nurse, physician, patient, first, second, suffix)
    print("Medication demo passed. Verified catalog permissions, distinct strengths, mandatory variant, independent dose, "
          "renewal, substitution, early stop, and preserved snapshots.")


if __name__ == "__main__":
    main()
