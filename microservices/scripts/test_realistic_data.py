import tempfile
import unittest
from collections import Counter
from datetime import date
from pathlib import Path
from unittest.mock import Mock

import realistic_data as data


class RealisticDataTest(unittest.TestCase):
    def test_seating_never_exceeds_a_room_in_any_period(self):
        capacity = sum(size for _, size in data.ROOMS) * len(data.PERIOD_HOURS)
        seats = Counter(data.seat(position) for position in range(capacity))
        for (room, _), taken in seats.items():
            self.assertLessEqual(taken, data.ROOMS[room][1])

    def test_each_pattern_of_the_default_unit_fits_the_rooms(self):
        statuses = [data.lifecycle_for(index, {"status": "Active"}) for index in range(60)]
        for parity in (0, 1):
            active = sum(1 for index, status in enumerate(statuses) if index % 2 == parity and status is None)
            self.assertLessEqual(active, sum(size for _, size in data.ROOMS) * len(data.PERIOD_HOURS))

    def test_session_weights_follow_the_prescribed_dry_weight(self):
        row = {"heparin_type": "Heparin", "anticoagulant_dose": "2500 IU", "access_site": "Left Radial",
               "needle_size": "G16", "weight_before_kg": 72.0, "target_weight_kg": 70.0, "bp_before_sys": 140,
               "bp_before_dia": 80, "blood_flow_ml_min": 300, "ven_pressure": 120, "tmp": 60,
               "anticoagulation_used": 1, "erythropoietin": 0, "venofer": 0}
        values = data.measurements(row, "note", 65.0)
        self.assertEqual((values["targetWeightKg"], values["weightBeforeKg"]), (65.0, 67.0))

    def test_weekly_dates_follow_the_pattern(self):
        days = list(data.pattern_dates(data.DAY_PATTERNS[0], date(2026, 12, 19), date(2026, 12, 25)))
        self.assertEqual([day.isoweekday() for day in days], [6, 1, 3])

    def test_the_journal_replays_and_refuses_another_identity_database(self):
        with tempfile.TemporaryDirectory() as directory:
            path, api = Path(directory) / "journal.jsonl", Mock()
            api.call.return_value = {"patientId": "one"}
            profiles = {"rana": {"staffId": "a"}}
            data.UnitSeeder(api, path, profiles).write("p0", "patients", "/api/patients", {"name": "x"}, "rana")
            api.call.reset_mock()
            again = data.UnitSeeder(api, path, profiles)
            self.assertEqual(again.write("p0", "patients", "/api/patients", {"name": "x"}, "rana"), {"patientId": "one"})
            api.call.assert_not_called()
            with self.assertRaisesRegex(RuntimeError, "different Identity"):
                data.UnitSeeder(api, path, {"rana": {"staffId": "b"}})


if __name__ == "__main__":
    unittest.main()
