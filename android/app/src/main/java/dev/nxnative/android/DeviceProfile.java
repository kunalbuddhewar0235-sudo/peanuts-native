package dev.nxnative.android;

import android.content.Context;
import android.os.Build;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Loads the checked-in device policy from APK assets. A profile is applied only when both
 * Android's device identity and the Vulkan readiness facts identify the intended hardware.
 * Null policy values are deliberately omitted so the host keeps its capability-based defaults.
 */
final class DeviceProfile {
    private static final String ASSET = "device-profiles/nothing-phone-3a-adreno810.json";

    private DeviceProfile() {}

    /** Adds conservative profile defaults before launcher and user settings, which retain precedence. */
    static String apply(Context context, Map<String, String> facts, List<String> env) {
        final Map<?, ?> root;
        try (InputStream in = context.getAssets().open(ASSET)) {
            Object parsed = Json.parse(new String(Streams.readAll(in), StandardCharsets.UTF_8));
            if (!(parsed instanceof Map)) return "device profile ignored: invalid root";
            root = (Map<?, ?>) parsed;
        } catch (IOException | IllegalArgumentException e) {
            return "device profile unavailable: " + e.getMessage();
        }

        Map<?, ?> device = object(root.get("device"));
        Map<?, ?> gpu = object(root.get("gpu"));
        String profileId = Json.str(root, "profile_id");
        if (Json.num(root, "schema_version") != 1 || profileId == null) return "device profile ignored: unsupported schema";

        if (!matches(device, gpu, facts, Build.MODEL, Build.SUPPORTED_ABIS.length == 0 ? "" : Build.SUPPORTED_ABIS[0],
                Build.VERSION.SDK_INT, ReadinessActivity.ramGib(context))) {
            return "device profile: no exact device/GPU match; runtime defaults retained";
        }

        int added = 0;
        Map<?, ?> memory = object(root.get("memory_policy"));
        added += appendSwitches(object(memory.get("image_cache")), env);
        added += appendSwitches(object(memory.get("low_ram_profile_keys")), env);
        added += appendSwitches(object(memory.get("placed_memory")), env);
        added += appendSwitches(object(root.get("gpu_policy")), env);
        return "device profile " + profileId + " matched; " + added + " conservative default(s) offered";
    }

    static boolean matches(Map<?, ?> device, Map<?, ?> gpu, Map<String, String> facts,
                           String model, String abi, int sdk, double ramGiB) {
        if (facts == null || model == null || abi == null) return false;
        String expectedModel = Json.str(device, "model");
        String expectedAbi = Json.str(device, "abi");
        long expectedSdk = Json.num(device, "android_api");
        long expectedRam = Json.num(device, "ram_gib");
        if (expectedModel == null || !expectedModel.equals(model) || expectedAbi == null || !expectedAbi.equals(abi)
                || expectedSdk != sdk || expectedRam < 1 || Math.abs(ramGiB - expectedRam) > 1.5) return false;

        String vendor = facts.get("gpu.vendor");
        String gpuName = facts.get("gpu.name");
        String expectedGpu = Json.str(gpu, "name");
        if (!"0x5143".equalsIgnoreCase(normalizeVendor(vendor)) || gpuName == null || expectedGpu == null) return false;
        return normalizeGpu(gpuName).contains(normalizeGpu(expectedGpu).replace("qualcomm ", ""));
    }

    private static String normalizeVendor(String value) {
        if (value == null) return "";
        try { return "0x" + Long.toHexString(Long.decode(value.trim())); }
        catch (NumberFormatException e) { return value.trim().toLowerCase(java.util.Locale.ROOT); }
    }

    private static String normalizeGpu(String value) {
        return value == null ? "" : value.replace("(TM)", "").replace("(R)", "")
                .replaceAll("\\s+", " ").trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static Map<?, ?> object(Object value) {
        return value instanceof Map ? (Map<?, ?>) value : java.util.Collections.emptyMap();
    }

    private static int appendSwitches(Map<?, ?> policy, List<String> env) {
        int count = 0;
        for (Map.Entry<?, ?> entry : policy.entrySet()) {
            if (!(entry.getKey() instanceof String) || !((String) entry.getKey()).matches("(DM|PN)_[A-Z0-9_]+")) continue;
            Object value = entry.getValue();
            if (value == null || !(value instanceof String || value instanceof Number || value instanceof Boolean)) continue;
            env.add(entry.getKey() + "=" + value);
            count++;
        }
        return count;
    }
}
