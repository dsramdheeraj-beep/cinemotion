# CineMotion Camera Tester

Android 12+ • designed for the Galaxy A16 5G (SM-A166P). The tester is independent of the Bluetooth controller.

From the android directory use JDK 17, Gradle 8.9 and SDK 35. Run
`gradle :tester:testDebugUnitTest :tester:assembleDebug`.
Use the latest successful Build Android APK run on camera-tester. Extract the artifact and install tester-debug.apk. GitHub runners generate fresh debug signing keys. Export your report before uninstalling an older build if the signatures conflict.

## Measurement procedure

1. Allow camera access. Choose the rear main camera (often ID 0). Leave at least 1 GB free for temporary video. Use a well-lit moving scene, keep the phone cool and leave the app foregrounded.
2. Start with 10 seconds per mode. Each supported mode writes a silent temporary MP4 and deletes it after measurement. Export report opens the Android file picker. Choose Downloads. The next run replaces the in-app report.
3. Repeat with 60 seconds per mode after the phone has cooled. Compare repeated passes for each codec and camera. A short pass cannot guarantee sustained recording under heat. Choose the highest passing resolution at your required frame rate.
4. Check the 3840×2160 @ 60 entries individually. Camera2 feeds the hardware codec directly without app scaling or interpolation. A pass confirms the exposed stream dimensions and cadence. Vendor processing, duplicated image content and true optical detail require independent scene analysis.

## Interpretation

Inventory covers public Camera2 IDs, MediaCodec output dimensions, minimum frame durations, AE ranges and separately advertised constrained high-speed modes. The matrix tests regular sessions only, requesting an AE range ending at the target and preferring a fixed range. An advertised ceiling is not a guaranteed combination. UNSUPPORTED means a prerequisite for this path is missing. FAIL includes runtime errors and rejected configuration attempts. One advertised hardware encoder per MIME is tried.

PASS requires MP4 finalization, matching encoder size, both timestamp spans at least 95% of the chosen duration, both average rates within 3%, strictly increasing timestamps, no gap over 250 ms, at most 1% estimated missing frames per stream and at most 1% count mismatch. Gaps are rounded to nominal frame periods. Sensor and encoder losses may overlap. Bitrate is encoded payload over presentation time. RAM is peak sampled app PSS, excluding separate system services. Manual capabilities come from metadata.
