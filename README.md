This is a Kotlin Multiplatform project targeting Android, iOS.

* [/iosApp](./iosApp/iosApp) contains an iOS application. Even if you’re sharing your UI with Compose Multiplatform,
  you need this entry point for your iOS app. This is also where you should add SwiftUI code for your project.

* [/shared](./shared/src) is for code that will be shared across your Compose Multiplatform applications.
  It contains several subfolders:
  - [commonMain](./shared/src/commonMain/kotlin) is for code that’s common for all targets.
  - Other folders are for Kotlin code that will be compiled for only the platform indicated in the folder name.
    For example, if you want to use Apple’s CoreCrypto for the iOS part of your Kotlin app,
    the [iosMain](./shared/src/iosMain/kotlin) folder would be the right place for such calls.
    Similarly, if you want to edit the Desktop (JVM) specific part, the [jvmMain](./shared/src/jvmMain/kotlin)
    folder is the appropriate location.

### Running the apps

Use the run configurations provided by the run widget in your IDE's toolbar. You can also use these commands and options:

- Android app: `./gradlew :androidApp:assembleDebug`
- iOS app: open the [/iosApp](./iosApp) directory in Xcode and run it from there.

### Running tests

Use the run button in your IDE's editor gutter, or run tests using Gradle tasks:

- Android tests: `./gradlew :shared:testAndroidHostTest`
- iOS tests: `./gradlew :shared:iosSimulatorArm64Test`

### On-device embeddings (ONNX)

`shared` uses ONNX Runtime with `intfloat/multilingual-e5-small` for on-device text embeddings
(100+ languages, including Russian — replaced `all-MiniLM-L6-v2`, whose tokenizer had zero
Cyrillic tokens and couldn't do semantic search on Russian text at all). Both the model and its
tokenizer are gitignored (too large for git, ~118 MB + ~17 MB) — download them manually and place
them at `shared/src/androidMain/assets/`:

- Model: [model_quantized.onnx](https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/onnx/model_quantized.onnx) → `shared/src/androidMain/assets/model_quantized.onnx`
- Tokenizer: [tokenizer.json](https://huggingface.co/intfloat/multilingual-e5-small/resolve/main/tokenizer.json) → `shared/src/androidMain/assets/tokenizer.json`

The tokenizer is SentencePiece Unigram (XLM-RoBERTa-style), not WordPiece — see
`shared/src/androidMain/kotlin/link/agroculturescare/embeddings/UnigramTokenizer.kt`. E5 models
require prefixing text with `"query: "` or `"passage: "` before embedding — see
`MultilingualE5Embedder.embedQuery`/`embedPassage`.

### On-device LLM (LiteRT-LM)

`shared` uses LiteRT-LM with **Gemma 4 E2B** for on-device text generation.
The model file (~2.6 GB, generic CPU/GPU build) is too large for `assets`/git — download it manually and push it
to the app's private storage on the device/emulator (not `adb push`-able directly: internal storage requires
`run-as` on a debug build):

- Model: [gemma-4-E2B-it.litertlm](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm) — use this exact file, not `-gpu`/`-web`/the NPU-specific variants
- Push it onto the device, then copy it into the app's `filesDir`:
  ```sh
  adb push gemma-4-E2B-it.litertlm /data/local/tmp/
  adb shell run-as link.agroculturescare cp /data/local/tmp/gemma-4-E2B-it.litertlm /data/data/link.agroculturescare/files/
  adb shell rm /data/local/tmp/gemma-4-E2B-it.litertlm
  ```

### Web search (Serper)

`shared` uses [Serper.dev](https://serper.dev)'s Google Shopping endpoint for `webSearch`
(prices/availability of pest-control products — not Yandex Search, which rejects Ukrainian
payment verification). The API key is read from `local.properties` (gitignored, never committed)
and exposed to the app via `BuildConfig.SERPER_API_KEY` (see `androidApp/build.gradle.kts`,
`link.agroculturescare.di.ConfigModule`):

```properties
# local.properties
SERPER_API_KEY=your-key-here
```

Without a key the app still builds — `WebSearchRepository` fails with a clear message only when
`webSearch` is actually called.

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html)…