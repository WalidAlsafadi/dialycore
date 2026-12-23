import unittest
from unittest.mock import patch

import demo_guard
from final_demo_rbac import CLINICAL, REPORTING, provision


class DemoGrantsTest(unittest.TestCase):
    def test_clinical_plan_preserves_separation_of_duties(self):
        self.assertEqual(set(CLINICAL), {"nurse", "physician"})
        for permissions in CLINICAL.values():
            self.assertFalse(any(code.startswith(("reporting.", "identity.")) for code in permissions))
            self.assertNotIn("scheduling.attendance.confirm", permissions)
        self.assertNotIn("patient.clinical.write", CLINICAL["nurse"])
        self.assertNotIn("treatment.access.approve", CLINICAL["nurse"])
        self.assertNotIn("treatment.session-events.record", CLINICAL["physician"])
        self.assertEqual(set(REPORTING), {"nurse"})

    def test_unsupported_grant_plan_is_refused(self):
        with patch("demo_guard.grant") as grant, self.assertRaises(RuntimeError):
            provision("docker", None, {"admin": ("patient.read",)})
        grant.assert_not_called()

    def test_grant_writes_override_receipt_and_named_audit_in_one_statement(self):
        with patch("demo_guard.require_synthetic"), \
                patch("demo_guard.identity_sql", return_value="[]") as sql:
            self.assertEqual(provision("docker", None, CLINICAL), [])
        sql.assert_called_once()
        statement = sql.call_args.args[2]
        for fragment in ("ON CONFLICT DO NOTHING", "demo_grant_receipt", "permission_code FROM inserted"):
            self.assertIn(fragment, statement)
        self.assertNotIn("'demo-admin'", statement)

    def test_revocation_is_reported_only_after_it_is_verified(self):
        with patch("demo_guard.require_synthetic"), \
                patch("demo_guard.identity_sql", side_effect=['[["demo-nurse","reporting.export"]]', "1"]):
            with self.assertRaisesRegex(RuntimeError, "could not be verified"):
                demo_guard.revoke("docker", None, temporary_only=True)

    def test_revocation_only_removes_receipted_allow_overrides(self):
        with patch("demo_guard.require_synthetic"), \
                patch("demo_guard.identity_sql", side_effect=["[]", "0"]) as sql:
            demo_guard.revoke("docker", None, temporary_only=True)
        statement = sql.call_args_list[0].args[2]
        self.assertIn("UPDATE demo_grant_receipt", statement)
        self.assertIn("AND temporary", statement)
        self.assertIn("AND o.allowed", statement)


if __name__ == "__main__":
    unittest.main()
