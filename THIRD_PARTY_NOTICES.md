# Third-party notices

Original TaskSense AI source code: MIT (LICENSE).

## On-device model

- **ONNX Runtime Android 1.19.2**, `com.microsoft.onnxruntime:onnxruntime-android:1.19.2`, MIT, Copyright Microsoft Corporation. Unmodified offline arm64 runtime. Upstream tag v1.19.2; full LICENSE and ThirdPartyNotices are bundled in `assets/legal/ONNX-Runtime-MIT.txt` and `ONNX-Runtime-ThirdPartyNotices.txt` (https://github.com/microsoft/onnxruntime/tree/v1.19.2).
- **BAAI/bge-small-zh-v1.5**, revision `7999e1d3359715c523056ef9478215996d62a620`, MIT; full notice `assets/legal/BGE-MIT.txt`. The bundled follow-up model and `vocab.txt` derive from it.
- **Follow-up model** (`app/src/main/assets/semantic/followup-int8.onnx`): fine-tuned from BGE after CrossWOZ, then on KdConv (https://github.com/thu-coai/KdConv, Apache-2.0), CrossWOZ (https://github.com/thu-coai/CrossWOZ, Apache-2.0) and own sentences. No corpus text is distributed. RiSAWOZ was looked at and not used: its data is non-commercial only.

## Phase 6 actual reuse

- **SnapCal** — Copyright (c) 2026 Hiroyasu Tazawa, MIT. Source: https://github.com/hiroyasu5/snapcal/blob/9210ac1d46b46a2d985a914e49bb817324b0622a/app/src/main/java/com/tazawa/snapcal/ocr/OnDeviceTextRecognizer.kt . Adapted into `app/src/main/kotlin/ai/tasksense/app/imageimport/MlKitChineseOcrEngine.kt`: retain asynchronous Task-to-coroutine bridge, line-box extraction and recognizer close; switch Japanese to bundled Chinese, move bounded API26 decoding into our repository, use worker completion and caller-managed bitmap lifetime. Full original copyright/license: `app/src/main/assets/legal/SnapCal-MIT.txt`. No SnapCal calendar writes, background screenshots, default duration or year guessing copied.
- **CanHub Android Image Cropper 4.7.0**, Gradle `com.vanniktech:android-image-cropper:4.7.0`; tag commit `b54e71f1d0b6b935baefd81df192af487fff14d9`. Apache-2.0. Copyright 2016 Arthur Teplitzki; Copyright 2013 Edmodo, Inc.; subsequent CanHub contributors. Actual unmodified binary library reuse: CropImageView crop/zoom/rotation in our ImageCropActivity. Upstream https://github.com/CanHub/Android-Image-Cropper ; full license `app/src/main/assets/legal/CanHub-Apache-2.0.txt`. No upstream NOTICE file in the audited tag tree.
- **ML Kit bundled Chinese Text Recognition 16.0.1**, Gradle `com.google.mlkit:text-recognition-chinese:16.0.1`. Google proprietary SDK and bundled model, NOT Apache-2.0 or MIT. Subject to https://developers.google.com/ml-kit/terms and incorporated https://developers.google.com/terms . Google terms state that image/text processing is on-device and describe SDK operational metrics. This APK explicitly removes INTERNET; no cloud OCR, remote model download or API keys. SDK/source/model are not relicensed by this project. Runtime distributions include Google Play Services/ML Kit dependencies under their respective Google terms and notices.
- **AndroidX ExifInterface 1.4.2**, Apache-2.0, https://developer.android.com/jetpack/androidx/releases/exifinterface ; runtime EXIF orientation handling. Existing bundled Apache-2.0 text applies.
- **Guava ListenableFuture 1.0** inherits Apache-2.0 from the resolved `guava-parent:26.0-android` POM; **javax.inject 1** is Apache-2.0 per https://github.com/javax-inject/javax-inject#license . They are unmodified transitive libraries; the bundled Apache-2.0 license applies. Their child POMs omit license entries, which is preserved truthfully in the inventory.
- **Resolved supporting components:** Google DataTransport 2.2.1/2.3.3/2.2.6 and Firebase components/encoders/annotations use Apache-2.0; Google Play Services base/basement/tasks and ODML image list the Android SDK License in their Maven POMs, https://developer.android.com/studio/terms.html . The Firebase components here are local SDK support, not Firebase Analytics or a configured cloud backend. Public coordinates, resolved versions, POM hashes and declared license URLs are bundled in `assets/legal/phase6-dependencies.json`; inherited POM licenses are explicitly marked by empty metadata and remain covered by the relevant upstream notices.
- Google `googlesamples/mlkit` commit `f1047837fe1e02d58063bfc30b830fad23ffbc35`, Apache-2.0 sample source, Copyright 2020 Google LLC: audited TextRecognitionProcessor/StillImageActivity for API usage only. **No sample code copied**; its plaintext OCR logging was deliberately not integrated. Sample source license does not cover the SDK.
- Kizitonwose Calendar, Tesseract4Android, PaddleOCR: audited alternatives only, no code, native libraries, models or assets distributed.

New manual event validation, Chinese event extraction, transaction integration, review UI, URI bounds and listener recovery were independently implemented for TaskSense AI. Sixty test images are author-created public synthetic artwork, test assets only; installed fonts used to render them are not redistributed. No real ticket or user photo is included.

| Component | Use | License / upstream |
|---|---|---|
| Gradle Wrapper 9.6.0 | Generated official scripts + wrapper jar | Apache-2.0; https://github.com/gradle/gradle/blob/v9.6.0/LICENSE |
| Android Gradle Plugin | Build only | Apache-2.0; https://android.googlesource.com/platform/tools/base/ |
| Kotlin / Compose compiler plugin | Build + Kotlin runtime | Apache-2.0; https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt |
| Kotlin coroutines | Runtime | Apache-2.0; https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt |
| AndroidX Compose/Material3/Activity/Lifecycle/DataStore | Runtime | Apache-2.0; https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt |
| AndroidX Room 2.8.5 | Runtime + schema compiler | Apache-2.0; AndroidX upstream above; https://developer.android.com/jetpack/androidx/releases/room |
| AndroidX WorkManager 2.12.0 | Deferrable reminder recovery and maintenance; no foreground worker | Apache-2.0; AndroidX upstream above; https://developer.android.com/jetpack/androidx/releases/work |
| KSP 2.3.12 | Build only | Apache-2.0; https://github.com/google/ksp/blob/main/LICENSE |
| Gson 2.11.0 | Structured-result codec; fixture evaluation | Apache-2.0; Copyright Google Inc.; https://github.com/google/gson/blob/main/LICENSE |
| JUnit 4.13.2 | Test only | EPL-1.0; https://github.com/junit-team/junit4/blob/main/LICENSE-junit.txt |
| AndroidX Test | Test only | Apache-2.0; https://github.com/android/android-test/blob/main/LICENSE |
| GitHub Actions checkout/setup-java/upload-artifact/setup-android | CI only; commits pinned in workflow | MIT; licenses in their public upstream repositories; not bundled app runtime |

Upstream components retain their own copyright and license terms. The Gradle-generated scripts retain their Apache license headers. Binary dependencies are resolved via Google Maven/Maven Central, with versions locked in build files.
No dependency source is relicensed by the project MIT license. Full upstream notices and transitive dependency obligations must be re-audited before a distribution/store release.
