# CinePro – Ultimate Professional Cinema & DSLR Camera

CinePro is a production-focused Android camera application built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Android Camera2**, **CameraX**, **OpenGL ES 2.0**, **MediaCodec / MediaMuxer**, **AudioRecord**, **Room**, **DataStore**, and **Android Keystore**.

## Core Architecture
- **Clean Architecture + MVVM**: Modular separation across `cameracore`, `camera2`, `camerax`, `hardware`, `photo`, `video`, `lut`, `monitoring`, `audio`, `ai`, `streaming`, `remote`, `cloud`, `security`, `data`, and `ui`.
- **Dual Camera Engine**:
  - **CameraX + Camera2 Interop** for reliable preview/capture/video lifecycle management and device compatibility.
  - **Direct Camera2 Control Applier & Characteristics Inspector** for manual ISO, shutter speed, cinema shutter angle, manual focus (diopters), Rack Focus A↔B, AE/AF/Lens lock, Kelvin WB + tint, flicker antibanding, distortion/aberration correction, and physical/logical lens inspection.
- **Hardware Capability Verification**:
  - Strictly detects hardware support from `CameraCharacteristics`, `CamcorderProfile`, `CameraExtensionCharacteristics`, `ConcurrentCameraIds`, and `MediaCodecList`.
  - Unsupported capabilities (e.g., fixed physical aperture, non-RAW sensors, missing 10-bit/Log profiles, missing high-speed FPS) are never fabricated and are honestly reported in the in-app **Hardware Compatibility & Feature Verification Report**.
- **On-Device GPU, Scopes & Audio**:
  - OpenGL ES 2.0 `SurfaceProcessor` with real-time 3D `.cube` LUT import & export, Lift/Gamma/Gain, RGB gains, sharpness, and horizontal/vertical flip.
  - YUV_420_888 telemetry analyzer for Luma/RGB Histograms, Waveform, RGB Parade, Vectorscope, Zebra, False Color, Focus Peaking, Anamorphic de-squeeze, and on-device offline AI exposure/composition hints.
  - Real-time `AudioRecord` dBFS / VU / PPM metering, wired/USB/Bluetooth input switching, 44.1/48/96 kHz probing, and standalone WAV/AAC recording.
- **Live Streaming, Multi-Cam LAN & Optional Sync**:
  - Direct TCP RTMP handshake + AMF0 + FLV/AVC live streamer with Android Keystore AES-256-GCM encrypted stream key storage.
  - Offline Wi-Fi LAN multi-camera host & controller with PIN pairing, 25×25 QR pairing matrix, and NTP clock offset sync.
  - Optional user-consented HTTPS team endpoint queue (disabled by default; offline-first local MediaStore & Room operation).

## Target Test Device Baseline (Motorola Moto G45 5G / Snapdragon 6s Gen 3 / Android 15)
- Automatic Level 1 / Level 2 / Level 3 classification per lens (`MAIN`, `ULTRAWIDE`, `TELEPHOTO`, `MACRO`, `FRONT`).
- Hardware-verified encoder & resolution matrices with Software MediaCodec fallback and 480p dual proxy recording.

## Building Debug APKs (GitHub Actions)
This project includes `.github/workflows/build-apk.yml` using Android Gradle Plugin `9.1.1`. Pushing to GitHub automatically compiles `:app:assembleDebug` and publishes `app-debug.apk`.
