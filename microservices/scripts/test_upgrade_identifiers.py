import unittest

from demo_data import upgrade_identifiers


class UpgradeIdentifiersTest(unittest.TestCase):
    def test_a_receipt_written_before_v4_follows_the_migration(self):
        old = {"lastName": "Demo Haddad", "hospitalPatientNumber": "DEMO-HOSP-942100"}
        self.assertEqual(upgrade_identifiers(old), {"lastName": "Haddad", "hospitalPatientNumber": "DC-942100"})

    def test_a_receipt_written_after_v4_is_left_as_it_is(self):
        new = [["nurse", "POST", "/api/patients", {"lastName": "Demo Concurrency", "hospitalPatientNumber": "DC-942190"}]]
        self.assertEqual(upgrade_identifiers(new), new)


if __name__ == "__main__":
    unittest.main()
