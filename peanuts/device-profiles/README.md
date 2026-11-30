# Android device tuning profiles

Files in `peanuts/device-profiles/` record device facts, conservative runtime policy and the measurements required before enabling device-specific overrides.

**Current status:** the Android launcher packages these JSON files as APK assets and applies a profile only after both the Android device identity and Vulkan readiness facts match. Only non-null switch values are added, before launcher and user settings; later user settings and `env.txt` retain precedence. This is conservative runtime integration, not a performance claim.

A null switch means leave the runtime's built-in, capability-based default in control. In particular, do not force placed memory, low-RAM placement, or a permanent GPU clock floor based only on the phone model. Test the system driver and each candidate custom driver separately.

For the Nothing Phone (3a) / Adreno 810 profile, the recorded self-test used the Qualcomm system Vulkan driver (Vulkan 1.3.284). A passing synthetic graphics self-test is not proof of game rendering compatibility or sustained thermal performance.

Run the validator locally:

```sh
python3 peanuts/tests/test_device_profiles.py
```
