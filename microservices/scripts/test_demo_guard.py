import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import demo_guard
from demo_data import LocalApi, ROLES, verify_identities
from final_demo_check import service_outage


ROWS = [{"staffId": f"id-{username}", "username": username, "displayName": name, "active": True, "roles": [role]}
        for username, (name, role) in demo_guard.ACCOUNTS.items()]
MARKER = {"deploymentId": "00000000-0000-0000-0000-000000000001", "project": "dialycore", "disposable": False}


class GuardTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = Path(directory.name)

    def write_marker(self):
        (self.directory / demo_guard.MARKER_FILE).write_text(json.dumps(MARKER), encoding="utf-8")

    def require(self, stored=MARKER, rows=ROWS, patients="3 0"):
        with patch("demo_guard.identity_sql", side_effect=[json.dumps(stored) if stored else "", json.dumps(rows)]), \
                patch("demo_guard.compose", return_value=patients):
            return demo_guard.require_synthetic("docker", self.directory)

    def test_matching_deployment_is_accepted(self):
        self.write_marker()
        self.assertEqual(self.require(), MARKER)

    def test_unmarked_deployment_is_refused_without_a_query(self):
        with patch("demo_guard.identity_sql") as sql, self.assertRaisesRegex(RuntimeError, "not marked"):
            demo_guard.require_synthetic("docker", self.directory)
        sql.assert_not_called()

    def test_marker_must_match_the_database(self):
        self.write_marker()
        for stored in (None, {**MARKER, "deploymentId": "00000000-0000-0000-0000-000000000002"}):
            with self.assertRaisesRegex(RuntimeError, "does not match"):
                self.require(stored=stored)

    def test_unexpected_accounts_or_patients_are_refused(self):
        self.write_marker()
        extra = [*ROWS, {**ROWS[0], "username": "real.person"}]
        inactive = [{**ROWS[0], "active": False}, *ROWS[1:]]
        promoted = [{**ROWS[0], "roles": ["NURSE", "SYSTEM_ADMIN"]}, *ROWS[1:]]
        for rows in (extra, inactive, promoted, ROWS[:2]):
            with self.assertRaisesRegex(RuntimeError, "Refusing to write"):
                self.require(rows=rows)
        with self.assertRaisesRegex(RuntimeError, "1 of 4 patient records"):
            self.require(patients="4 1")

    def test_default_project_cannot_be_disposable(self):
        with patch("demo_guard.identity_sql") as sql, self.assertRaisesRegex(RuntimeError, "isolated project"):
            demo_guard.mark("docker", self.directory, disposable=True)
        sql.assert_not_called()


class IdentityTest(unittest.TestCase):
    def verify(self, **override):
        accounts = {row["username"]: row for row in ROWS}
        profiles = {actor: {"staffId": f"id-{username}", "displayName": demo_guard.ACCOUNTS[username][0],
                            "roles": [role], "permissions": ["identity.staff.manage"] if actor == "admin" else []}
                    for actor, (username, role) in ROLES.items()}
        for actor, values in override.items():
            profiles[actor].update(values)
        api = LocalApi({})
        with patch.object(api, "login"), patch.object(api, "call", side_effect=lambda actor, _: profiles[actor]):
            return verify_identities(api, accounts)

    def test_expected_identities_are_accepted(self):
        self.assertEqual(set(self.verify()), set(ROLES))

    def test_wrong_identity_or_privilege_is_refused(self):
        for override in ({"nurse": {"staffId": "other"}}, {"nurse": {"displayName": "Someone"}},
                         {"admin": {"permissions": ["identity.staff.manage", "patient.read"]}},
                         {"physician": {"permissions": ["identity.staff.manage"]}}):
            with self.assertRaises(RuntimeError):
                self.verify(**override)


class SessionCleanupTest(unittest.TestCase):
    def test_only_recorded_sessions_are_revoked_and_the_journal_is_cleared(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = Path(directory) / "sessions.json"
            journal.write_text(json.dumps([["nurse", "stale"]]), encoding="utf-8")
            api = LocalApi({"nurse": "unused"}, journal)
            calls = []

            def request(path, token=None, method="GET", body=None, key=None):
                calls.append(path)
                if path.endswith("/login"):
                    return 200, {"accessToken": "a", "refreshToken": "r", "staff": {"sessionId": "current"}}
                return (401, None) if path.endswith("/me") else (204, None)

            api.request = request
            api.close()
            self.assertEqual([path for path in calls if path.endswith("/revoke")],
                             ["/api/identity/sessions/stale/revoke", "/api/identity/sessions/current/revoke"])
            self.assertEqual(json.loads(journal.read_text(encoding="utf-8")), [])

    def test_failed_revocation_stays_journaled(self):
        with tempfile.TemporaryDirectory() as directory:
            journal = Path(directory) / "sessions.json"
            api = LocalApi({"nurse": "unused"}, journal)
            api.request = lambda path, *_, **__: (
                (200, {"accessToken": "a", "refreshToken": "r", "staff": {"sessionId": "s"}})
                if path.endswith("/login") else (503, None))
            api.login("nurse")
            with self.assertRaisesRegex(RuntimeError, "remain open"):
                api.close()
            self.assertTrue(json.loads(journal.read_text(encoding="utf-8")))


class OutageTest(unittest.TestCase):
    def test_outage_is_refused_outside_a_disposable_deployment(self):
        with patch("demo_guard.require_synthetic", return_value=MARKER), \
                patch("final_demo_check.compose") as compose, self.assertRaisesRegex(RuntimeError, "disposable"):
            with service_outage("docker", None, "audit-service"):
                pass
        compose.assert_not_called()

    def test_restart_failure_keeps_the_original_failure(self):
        def compose(*args, **_):
            if "up" in args:
                raise RuntimeError("restart broke")
            return "container"

        with patch("demo_guard.require_synthetic", return_value={**MARKER, "disposable": True}), \
                patch("final_demo_check.compose", side_effect=compose), \
                self.assertRaisesRegex(RuntimeError, "assertion broke.*restart broke"):
            with service_outage("docker", None, "audit-service"):
                raise RuntimeError("assertion broke")

    def test_service_is_restored_after_a_failed_check(self):
        with patch("demo_guard.require_synthetic", return_value={**MARKER, "disposable": True}), \
                patch("final_demo_check.compose", return_value="container") as compose, \
                self.assertRaisesRegex(RuntimeError, "assertion broke"):
            with service_outage("docker", None, "audit-service"):
                raise RuntimeError("assertion broke")
        self.assertIn("up", compose.call_args.args)


if __name__ == "__main__":
    unittest.main()
