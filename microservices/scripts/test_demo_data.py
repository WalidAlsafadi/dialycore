import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

from demo_data import Seeder, patient_fixtures


class DemoDataTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "manifest.json"
        self.api = Mock()
        self.profiles = {"nurse": {"staffId": "nurse", "permissions": []}}

    def seed(self):
        return Seeder(self.api, self.path, self.profiles)

    def test_patient_fixture_identifiers_are_stable_and_unique(self):
        rows = list(patient_fixtures())
        self.assertEqual(rows, list(patient_fixtures()))
        self.assertEqual(len(rows), 32)
        for field in ("hospitalPatientNumber", "governmentId"):
            self.assertEqual(len({row[field] for _, row in rows}), 32)

    def test_persisted_receipt_prevents_mutation_on_rerun(self):
        self.api.call.return_value = {"patientId": "fixture"}
        first = self.seed().write("row", "patients", "/api/patients", {"value": "demo"})
        self.api.call.reset_mock()
        self.assertEqual(self.seed().write("row", "patients", "/api/patients", {"value": "demo"}), first)
        with self.assertRaisesRegex(RuntimeError, "changed"):
            self.seed().write("row", "patients", "/api/patients", {"value": "changed"})
        self.api.call.assert_not_called()

    def test_uncertain_post_reuses_same_idempotency_key(self):
        self.api.call.side_effect = [RuntimeError("network interrupted"), {"sessionId": "fixture"}]
        with self.assertRaisesRegex(RuntimeError, "interrupted"):
            self.seed().write("draft", "sheets", "/api/treatment-sheets", {"patientId": "fixture"})
        self.seed().write("draft", "sheets", "/api/treatment-sheets", {"patientId": "fixture"})
        first, retry = self.api.call.call_args_list
        self.assertEqual(first, retry)
        self.assertIsNotNone(first.args[4])

    def test_unkeyed_transition_recovers_from_owner_read(self):
        self.api.call.side_effect = [{"state": "DRAFT"}, RuntimeError("network interrupted"),
                                     {"state": "IN_PROGRESS"}]
        args = ("start", "starts", "/api/treatment-sheets/fixture", {"revision": 0}, "state", "IN_PROGRESS")
        with self.assertRaisesRegex(RuntimeError, "interrupted"):
            self.seed().transition(*args, method="PUT")
        self.assertEqual(self.seed().transition(*args, method="PUT"), {"state": "IN_PROGRESS"})
        self.assertEqual(self.api.call.call_count, 3)

    def test_registration_refuses_a_conflicting_reserved_number(self):
        _, patient = next(patient_fixtures())
        self.api.call.return_value = [{**patient, "governmentId": "different", "patientId": "existing"}]
        with self.assertRaisesRegex(RuntimeError, "different record"):
            self.seed().register(0, patient)
        self.api.call.assert_called_once()
        self.assertTrue(self.api.call.call_args.args[1].startswith("/api/patients?search="))

    def test_manifest_refuses_different_identity_database(self):
        self.seed().save()
        self.profiles["nurse"]["staffId"] = "another-deployment"
        with self.assertRaisesRegex(RuntimeError, "different Identity"):
            self.seed()
