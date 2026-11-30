#!/usr/bin/env python3
"""Validate checked-in Android device tuning profiles against the runtime's documented switches.

This is deliberately a policy/schema check, not a claim that a profile is loaded by the APK.
A profile may only set switches that exist in docs/env_switches.tsv; null means leave the
runtime's capability- and pressure-based default untouched.
"""
import json
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
PROFILE_DIR = ROOT / "peanuts/device-profiles"
SWITCHES = ROOT / "docs/env_switches.tsv"


def known_switches():
    names = set()
    for line in SWITCHES.read_text(encoding="utf-8").splitlines():
        cols = line.split("\t")
        if cols and re.fullmatch(r"[A-Z][A-Z0-9_]+", cols[0]):
            names.add(cols[0])
    return names


class DeviceProfiles(unittest.TestCase):
    def test_profiles_are_valid_and_conservative(self):
        files = sorted(PROFILE_DIR.glob("*.json"))
        self.assertTrue(files, "no device profiles found")
        known = known_switches()
        for path in files:
            with self.subTest(profile=path.name):
                data = json.loads(path.read_text(encoding="utf-8"))
                self.assertEqual(data.get("schema_version"), 1)
                self.assertRegex(data.get("profile_id", ""), r"^[a-z0-9-]+$")
                dev = data["device"]
                self.assertTrue(dev["model"])
                self.assertGreaterEqual(dev["ram_gib"], 1)
                self.assertEqual(dev["abi"], "arm64-v8a")
                self.assertTrue(data["gpu"]["name"])
                self.assertEqual(data["gpu"]["driver_policy"], "capability-based")
                self.assertEqual(data["cache_policy"]["pipeline_cache"], "persistent")
                self.assertTrue(data["cache_policy"]["do_not_clear_valid_cache_on_start"])
                # Every non-null switch in the policy must exist in the shipped settings table.
                for section in ("image_cache", "low_ram_profile_keys", "placed_memory"):
                    for key, value in data["memory_policy"][section].items():
                        if key.startswith("DM_") and value is not None:
                            self.assertIn(key, known, f"{path.name}: undocumented switch {key}")
                for key, value in data["gpu_policy"].items():
                    if key.startswith(("DM_", "PN_")) and value is not None:
                        self.assertIn(key, known, f"{path.name}: undocumented switch {key}")
                # Never ship unmeasured forced values for high-risk controls.
                for section, keys in (
                    ("memory_policy", ("DM_VK_PLACED", "DM_VK_LOW_RAM")),
                    ("gpu_policy", ("PN_GPU_FLOOR_BEAT", "DM_VK_GPU_FLOOR")),
                ):
                    obj = data[section]
                    for key in keys:
                        self.assertIsNone(obj.get(key), f"{path.name}: {key} needs device measurements")
                self.assertEqual(data["validation"]["status"], "profile-only-not-yet-applied-or-benchmarked")


if __name__ == "__main__":
    unittest.main()
