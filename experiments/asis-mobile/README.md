# ASIS Spatial Scanner — capture V01

Experimental Android capture harness for the existing ASIS / S24 research track, not a mapping product. Parent physical-evidence gate: [Acoustic-Mesh #4](https://github.com/ndrorchestration/Acoustic-mesh/issues/4). Track authority: [S24 next phase](https://github.com/ndrorchestration/Meshsense/blob/main/docs/ASIS_S24_NEXT_PHASE.md). The proposed shared observation envelope in [draft PR #13](https://github.com/ndrorchestration/Acoustic-mesh/pull/13) is not an admitted dependency; this raw capture format must later be adapted only after contract review.

## Build and device preflight

Use JDK 17, Android SDK 35 and Gradle 8.9 (AGP 8.7.3). No Gradle wrapper is bundled. From this directory, with a clean checked-out source revision:
```sh
gradle --no-daemon :app:assembleDebug -PsourceRevision="$(git rev-parse HEAD)"
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
Build source revision is a supplied claim, not cryptographic attestation. Do not publish recordings or private room geometry to GitHub. No internet, camera, location or background capture permissions. Export explicitly via Android's document picker; cache files may remain until app data/cache is cleared.

## First acquisition

1. Start with phone stationary, in a quiet room you are permitted to record; obtain consent of anyone nearby.
2. Capture silence, then a separate short session with one gentle clap at a time and pauses; mark known stationary positions. Record independent dimensions, source placement and temperature privately.
3. Repeat at least five times per condition, including a no-clap control. Export evidence ZIPs.
4. Evaluate waveform integrity, clipping, per-stream timestamp progression, rates, missing data, audio timestamp anchors and uncertainty before any ranging experiment. A handclap is not a calibrated co-located emitter and cannot establish wall distance by itself.
5. Next increment: controlled low-volume audible chirp with calibrated transmit reference and repeatable fixture; then matched filtering and known-wall distance errors. No pose/room inference until the applicable calibration and validation gates pass.

## Format

ZIP contains manifest.json (device/stream inventory, configuration, SHA-256 hashes, capture status), audio.pcm (mono PCM16 little-endian), audio-timestamps.jsonl (raw AudioRecord timestamp polls, including failure codes), sensors.jsonl (Android device-frame raw values and event timestamps), markers.txt (user marker timestamps). BOOTTIME is requested for audio anchors and used by sensor timestamps; alignment itself is not verified. Sensor units are Android API type-specific, rotation-vector values are not position. Virtual/hardware status is UNKNOWN. Timestamp polls are not proof of loss-free capture. The source may fall back to MIC, possibly processed; do not compare routes as equivalent without calibration.

References: [AudioRecord](https://developer.android.com/reference/android/media/AudioRecord), [AudioTimestamp](https://developer.android.com/reference/android/media/AudioTimestamp), [SensorEvent](https://developer.android.com/reference/android/hardware/SensorEvent), [AGP 8.7](https://developer.android.com/build/releases/agp-8-7-0-release-notes).

## Evidence boundary

Source implementation only until an exact-head Android build succeeds. No S24 field results, map accuracy, calibrated motion, sensor fusion, CSI capture or FM-01 compensation are established. No MeshSense runtime or frozen failure matrix changes. No automatic merge or deployment.
