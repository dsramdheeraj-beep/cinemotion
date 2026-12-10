# CineMotion Advanced

CineMotion is an Android 12+ motion controller for DJI Osmo Mobile gimbals that expose the OM Research Bluetooth service. The original Web Bluetooth controller and experimental shot planner are also in this repository.

## Use the Android app

1. Power on the gimbal. In **Control**, grant Nearby Devices access, tap **Scan for gimbals**, and select your device. Clear the Bluetooth name filter if your gimbal uses a different name. Allow notifications to see the countdown and cancel a run while another app is in front.
2. Choose Relative, Absolute, or Speed mode. Enter yaw, pitch, roll, and duration, then tap **Move now** to send one move.
3. In **Teach & Replay**, tap **Start teaching** and demonstrate using **Move now**. **Use taught moves** copies the recorded commands and pauses to **Program**. Teach mode records app commands, so repeat relative moves from the same starting orientation.
4. In **Program**, add, edit, or reorder rotation steps and set the countdown before playback. Use **Save program** to keep the steps and countdown in **Library**.
5. Tap **Start program** to run in CineMotion, or **Start + ProShot** to open ProShot during a nonzero countdown. Start and stop camera recording in ProShot. CineMotion's connected-device foreground service holds the Bluetooth session and runs the queued motion. The app and its notification both offer **Cancel movement**.

The [OM Research reference implementation](https://github.com/alkersan/om-research) reports gimbal tests on OM2, OM3, and OM4. The native app uses the same Bluetooth service, commands and packet layout. The unit tests compare those packets with the web implementation. Physical gimbal and ProShot interoperability require a device test.

## Build

The **Build Android APK** GitHub Actions workflow tests the packet encoder, builds a signed debug APK, and uploads it as **CineMotion-Advanced**. Download the artifact from a successful run and extract `app-debug.apk` to install on Android 12 or newer.

To build locally, use JDK 17, Gradle 8.9, and Android SDK 35. In `android/`, run `gradle testDebugUnitTest assembleDebug`. The APK is at `android/app/build/outputs/apk/debug/app-debug.apk` from the repository root.
