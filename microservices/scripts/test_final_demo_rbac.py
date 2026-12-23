import unittest
from unittest.mock import patch
from uuid import UUID

from final_demo_rbac import CLINICAL, REPORTING, provision, remove_temporary_reporting


NURSE_ID = str(UUID(int=1))
PHYSICIAN_ID = str(UUID(int=2))
PROFILES = {"nurse": {"staffId": NURSE_ID}, "physician": {"staffId": PHYSICIAN_ID}}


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

    @patch("final_demo_rbac.identity_sql", return_value="[]")
    def test_provision_replay_preserves_existing_overrides(self, sql):
        self.assertEqual(provision("docker", None, PROFILES, CLINICAL), [])
        statement = sql.call_args.args[2]
        self.assertIn("ON CONFLICT DO NOTHING", statement)
        self.assertIn("LOCAL_DEMO_PERMISSION_GRANTED", statement)
        self.assertIn("FROM inserted", statement)
        self.assertNotIn("demo-admin", statement)

    @patch("final_demo_rbac.identity_sql")
    def test_reporting_cleanup_limits_scope_to_inserted_grants(self, sql):
        remove_temporary_reporting("docker", None, PROFILES, [[NURSE_ID, "reporting.patient.read"]])
        statement = sql.call_args.args[2]
        self.assertIn("reporting.patient.read", statement)
        self.assertNotIn("reporting.unit.read", statement)
        self.assertIn("LOCAL_DEMO_PERMISSION_REMOVED", statement)
        with self.assertRaises(RuntimeError):
            remove_temporary_reporting("docker", None, PROFILES, [[PHYSICIAN_ID, "reporting.patient.read"]])
        self.assertEqual(sql.call_count, 1)
