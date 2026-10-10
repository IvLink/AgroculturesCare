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

* `:web:model` contains KMP search contracts; Android-only `:web:domain` owns the Serper
  repository, Ktor client, use case and Koin module. `androidApp` supplies the API-key config.
* `:dose:model` and `:dose:domain` contain the KMP dose contract, calculation and DI.
  `:dose:formatting` contains the shared text formatter used by diagnosis and the agent tool.
* `:rag:model` contains Kotlin-only KMP search/answer contracts; Android-only `:rag:domain` owns
  Markdown loading, indexing, E5/ONNX, ObjectBox integration, reranking, Gemma and their Koin module.
  Agent and diagnosis consume it from their domain modules.
* `:agent:model` owns the use-case/progress contracts; `:agent:domain` owns Koog, tools and lazy DI;
  `:agent:ui-flow` owns the screen, UI state/actions and Android ViewModel/DI. Its UI layer depends
  on the contracts, not the agent domain. Shared Markdown rendering lives in `:ui-core`.
* `:diagnosis:model` owns the step/query contracts; `:diagnosis:domain` owns QueryBuilder use cases
  and lazy wiring; `:diagnosis:ui-flow` owns the screen, state/actions, ViewModel and saved snapshot.
  `:shared` composes the two feature screens and the Navigation graph; its domain dependencies are
  test-only.
* `:core` and all feature `:model` modules are Kotlin-only KMP libraries with JVM and iOS targets; their
  Android consumers use the JVM variant. Shared Android/KMP Gradle settings and the JVM 17 target
  live in the [build-logic](build-logic/) convention plugins, along with reusable Android
  host/device test setup. `:shared` keeps its own test setup to pass instrumentation arguments.
* `:history:model` owns observation contracts; `:history:domain` owns validation/query use cases and
  thin repositories; `:history:android-data` owns SQLiteOpenHelper and private thumbnail files;
  `:history:ui-flow` owns the real list, filters, deletion and recommendation navigation.

### Documentation

- **Current Android UI:** Camera / History / Plot (`Участок`). History now persists analyzed phone
  frames, thumbnails and classifier metadata, supports date/result filters and deletion, and opens
  recommendations for disease candidates. Agro-search is a pushed standalone flow without bottom tabs.
  Plot has four demo readings, a SQLite-backed rolling 24-hour chart and scenario controls.
  Configured debug builds fetch live weather for the phone's location, including approximate
  permission support. Current weather and forecast intervals have separate cards; navigation
  uses monochrome icons. See the [verification report](docs/plans/current/verification-2026-10-09.md).
  Pi and push are not connected yet. See [OpenWeather setup](docs/plans/current/openweather.md).
- **[Актуальный план разработки](docs/plans/current/README.md)** — состояние проекта и порядок
  работ сейчас без оборудования, после покупки Pi/датчиков и в следующем сезоне.
  [История телефона](docs/plans/current/history.md), [теплица](docs/plans/current/greenhouse-monitoring.md)
  и [каталог датчиков](docs/plans/current/greenhouse-sensors.md) находятся в той же папке.
- [docs/ml-concepts.md](docs/ml-concepts.md) — **start here.** Every concept this project touches,
  from tensors to OpenCL, tied to the code and the measured numbers: retrieval, reranking,
  quantization, KV-cache, runtimes, and the mistakes that cost the most.
- [docs/phone-photo-pilot.md](docs/phone-photo-pilot.md) — the owner-labeled phone-photo pilot,
  grouped split, local Colab bundle, and experimental nine-class fine-tune procedure.
- [docs/function-calling.md](docs/function-calling.md) — the agent, prompted tool calling, and the
  six malformed shapes the model actually produces.
- [docs/memory-profiling.md](docs/memory-profiling.md) — what fits on a 6 GB phone and why.
- [docs/gpu-backend.md](docs/gpu-backend.md) — GPU vs CPU, measured.
- [docs/rag-cross-contamination.md](docs/rag-cross-contamination.md) — why the reranker is off.
- [docs/eval-questions.md](docs/eval-questions.md) — the eval set.

### Running the apps

Use the run configurations provided by the run widget in your IDE's toolbar. You can also use these commands and options:

- Android app: `./gradlew :androidApp:assembleDebug`
- iOS app: open the [/iosApp](./iosApp) directory in Xcode and run it from there.

The app has an in-app model download screen backed by an R2 manifest, with progress, retry and
resume. Manifest and model streaming now use Ktor; offline startup requires verified cached
manifest metadata/files. The manual push instructions below are for development and instrumented tests; when
loading the regular debug app manually, use `link.agroculturescare` instead of the test app.
The knowledge base is not a downloaded model:
`bolezni-tomat.md` ships inside the APK and is indexed into ObjectBox on the first launch —
once per index version. `MarkdownChunker` reads entry (`##`) and section (`###`) headings;
PDF extraction is no longer part of the Android pipeline. The screen shows indexing as a state
of its own; every later launch goes straight to the question field.

### The screen

Two entry points, and the difference between them is who picks the tool.

**The step flow (main).** `MainActivity` -> `DiagnosisViewModel` -> disease -> knowledge search plus
one Gemma call -> «Найти препараты» -> Serper -> «Рассчитать» -> arithmetic. The screen calls one
tool per step; the model calls none. That is one LLM call for the whole scenario, on step 1: step 2
is an HTTP request and step 3 is arithmetic.

`QueryBuilder` composes both queries from the retrieved record's **metadata**, never from the
model's prose. The «Возбудитель» section says whether it is a fungus, a virus or a nutrient
deficiency, and «Переносчик» names the insect, so MiniRAG's rule — no product kills a virus, buy an
insecticide against its vector — is executed by code. Asking the model to compose the query was
measured and does not work on a phone: it produced «фунравурус крапчатость листьев томата купить».

**The free question (secondary).** The search icon in the toolbar opens a screen whose text goes to
the Koog agent, which picks tools itself. Everything the agent needs is still here and still tested.

The UI (commonMain) knows nothing about Koog or LiteRT-LM: it takes state and callbacks, which is
also why the iOS target still compiles without either behind it.

Four things about that wiring are worth knowing:

- **The use cases arrive as providers, not values.** Building `AskAgentUseCase` pulls in
  `GemmaEngine` (2.6 GB, 15 s to load on the GPU backend), and `PrepareKnowledgeUseCase` pulls in
  the embedder. A ViewModel is constructed on the main thread, so taking them by value would open
  the app straight into an ANR.
- **Progress comes from Koog's events, not from guesses.** `agent.run()` is a single suspend call
  that takes a minute or two and says nothing while it runs. `AgentProgress` is filled from
  `onToolCallStarting`/`onToolCallCompleted`, so the screen can name the tool running right now and
  list under the answer which tools actually ran — the answer itself is a bare string and carries no
  provenance at all.
- **Cancel talks to the runtime, not to the coroutine.** The time goes into
  `Conversation.sendMessage`, a blocking native call with no suspension points inside it: cancelling
  the coroutine changes nothing until that call returns on its own. `AgroAgentRepository` translates
  cancellation into `GemmaEngine.cancel()` (`cancelProcess`), which is what actually stops it.
- **Camera detection is the main entry point.** «ОПРЕДЕЛИТЬ ПО КАМЕРЕ» at the bottom of the
  preview analyses one frame when both ONNX models are available; manual disease entry is on the
   agro-search screen alongside the separate free-question agent. Camera disease predictions are currently
  shown as **unconfirmed candidates**. The user can start the step-flow RAG from the candidate
  card with a separate "Get recommendations" action; healthy and uncertain results do not
  start RAG. Manual disease entry still works. The classifier needs independent field validation.

**Compose Multiplatform pins `material3` on its own version line, and it has to track the rest of
Compose.** `material3 1.11.0-alpha07` (androidx `1.5.0-alpha17`) against `foundation 1.12.0` builds
and passes every test, then dies on the first screen with a text field:
`AbstractMethodError: CustomStyle.applyStyle` from `TextFieldDefaults`, and `OutlinedTextField`
throwing `Collection contains no element matching the predicate` out of its measure policy. Nothing
in the source is wrong — material3 was compiled against a different `foundation`. Caught by
launching the app on the phone, not by the suite: no test renders a text field. Fixed by moving
material3 to `1.12.0-alpha03`, the line that matches Compose `1.12.0`.

**What came back from MiniRAG, and what deliberately did not.** MiniRAG (`E:\AI\MiniRag`, also
Kotlin + Koog) answered these questions well, so its pipeline is the reference. Re-read line by
line, four things were missing here and are now in:

- **One tool call per turn.** MiniRAG gets this for free — Ollama gives Gemma native function
  calling, so it emits one call and composes the next one having seen the result. Prompted tool
  calling guarantees nothing, so the queue is now enforced (`MAX_TOOL_CALLS_PER_RESPONSE = 1`). The
  graph shape was never the difference: `agroStrategy` and our `singleRunStrategy()` are the same
  three nodes.
- **Links to the products — but written by us, not by the model.** MiniRAG tells the model to emit
  `[Name](URL) — ориентировочно 450 грн, магазин X`, and on a desktop model that works. Gemma 4 E2B
  cannot transcribe a 300-character percent-encoded Google Shopping URL: it broke on the third
  character. It garbles prices and shop names too («287779 грн» for 287,79, «ROZKA» for Rozetka).
  So the model never sees that data. It gets numbered titles — enough to notice the results are
  off-topic — and the offers, with real links and prices, are appended to the finished answer from
  `WebSearchCitations`. The UI renders Markdown, so the links are tappable and `**bold**` stops
  leaking asterisks into the text.
- **Five offers, not two.** Both projects ask Serper for 5; ours then truncated the tool result at
  1000 chars, and a single URL cost more than the title, price and shop together. With the URLs out
  of the model's view an offer is ~120 chars instead of ~400, and all five fit.
- **The viral-disease rule.** MiniRAG tells the model that no product kills a virus: take the
  vector (whitefly, aphid, thrips) from the knowledge base and search for an insecticide against
  it. That only works if the knowledge search runs first — which is the same fix as the first item.

Left out on purpose: `decomposeQuestion` (MiniRAG splits the question into subqueries with an extra
LLM call before every search). On a phone that is another 20-40 s per question, and the reason it
exists there — a section missing from the candidate pool entirely — is not reproduced here:
measured on "жёлтая курчавость листьев", the pool already carries Возбудитель, Переносчик, Симптомы
and Меры борьбы. Also left out: the groundedness judge and the threshold calibrator, which are
eval-time tools in MiniRAG and exist here as `@Probe` tests.

`AppWiringTest` is the only test that builds the production Koin graph and asks it for something.
It exists because everything else assembles the agent by hand, and that is how a broken
registration (`AIAgent(...)` returns `GraphAIAgent`, Koin indexes by the returned class,
`AgroAgentRepository` asks for `AIAgent`) stayed green in tests while the app would have died on
its first question.

### Running tests

Use the run button in your IDE's editor gutter, or run tests using Gradle tasks:

- Android tests: `./gradlew :shared:testAndroidHostTest`
- iOS tests: `./gradlew :shared:iosSimulatorArm64Test` — the target builds, but there are no iOS
  tests yet: everything under test so far (ONNX, LiteRT-LM, ObjectBox) is Android-only.

Instrumented tests need a device with the model files in place (see the sections below). Run them
excluding probes:

```
./gradlew :shared:assembleAndroidDeviceTest
adb install -r -t shared/build/outputs/apk/androidTest/shared-androidTest.apk
adb shell am instrument -w -e notAnnotation link.agroculturescare.Probe   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner
```

RAG/agent integration tests and retrieval probes index the same bundled Markdown as the app,
extracted through `BundledKnowledge` from the instrumentation **targetContext**. Tests with an
isolated database use `withBundledKnowledgeFile`, which removes the temporary file even if indexing
fails and does not touch the app-style index marker. `AppWiringTest` separately exercises
`PrepareKnowledgeUseCase`, including its marker and idempotency. No separate PDF test asset is needed.

To build the migrated tests without a connected device:

```sh
./gradlew :shared:testAndroidHostTest :shared:assembleAndroidDeviceTest
```

This checks host tests (including the real Markdown asset's late-blight sections/pathogen) and
instrumentation APK compilation/packaging. It does not run on-device retrieval or generation.

**Check the output, not the exit code.** `am instrument` returns 0 even when the process is killed
mid-run: the whole suite shares one process, and on a device that runs out of memory it dies and
silently skips everything after the crash. A run that ended early prints
`INSTRUMENTATION_RESULT: shortMsg=Process crashed` — that line, not the exit code, is the verdict.

**On a device with ~6 GB, run one class per process.** The single-process sweep there is a coin
flip — measured 2 passes out of 5 attempts. The cause is not any single test: the sweep loads and
closes the LiteRT-LM engine about nine times (`GemmaSmokeTest` and `RagIntegrationTest` have three
methods each, every one building its own Koin graph), and native memory is not fully returned to
the OS on close. RSS creeps up across the run and the process was killed at 2.99 GB after 11 of 14
tests, even though a single Gemma load peaks at ~2 GB.

Per class, every test starts clean. Verified on POCO F3: 12 classes out of 12, zero memory kills.

```
for c in <test classes>; do
  adb shell am kill-all
  adb shell am instrument -w -e class $c <runner>
done
```

**The `am kill-all` line is the whole point of that loop, not decoration.** A separate
`am instrument` per class already gives each one a fresh process — and that is still not enough,
because native memory from the previous run has not been returned to the OS by the time the next
one starts. Skipping it (measured: four classes back to back, no `kill-all`) had the system reap
Bluetooth, the camera and four other apps before it got to the test process, and the run died
mid-eval. Leave a running instance of the app itself out of the way too: it holds Gemma.

Classes annotated `@Probe` are diagnostic instruments, not regressions: they print measurements,
some assert nothing, and the heaviest one takes ~5 minutes. The cross-encoder tests are there
too — it ships disabled (`RERANK_MODE=OFF`), so running them in the default sweep would only
create the appearance of covering a feature that is not in the build. Run one when you need it:

```
adb shell am instrument -w -e class link.agroculturescare.rag.PipelineStageProbeTest   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner
```

The cross-encoder probes need `model_int8.onnx` in `filesDir` (see the reranker section below).

**Probe output goes to logcat, not to the `am instrument` stream.** Everything a test `println`s is
only visible as `System.out`, so read it separately:

```
adb logcat -d -s System.out
```

### Tomato leaf classifier (ONNX)

`scan` runs a fail-closed two-stage pipeline:

1. The FP32 tomato-leaf suitability gate reads a `160x160` RGB crop and accepts it only when the
   `supported` probability is at least `0.46`.
2. The static INT8 QDQ tomato9 classifier runs only for an accepted frame.

Both files must exist in `filesDir/tomato9`; otherwise automatic analysis reports unavailable, the camera
remains a preview and the manual disease field continues to work. Deliver both models after
installing a debug APK:

```sh
adb shell run-as link.agroculturescare mkdir -p files/tomato9
adb push model/tomato9/leaf_gate_v4/export/tomato_leaf_gate_v4_yolo26n_cls_fp32.onnx /data/local/tmp/
adb push model/tomato9/tomato9_yolo26n_cls_int8_qdq.onnx /data/local/tmp/
adb shell run-as link.agroculturescare cp /data/local/tmp/tomato_leaf_gate_v4_yolo26n_cls_fp32.onnx files/tomato9/
adb shell run-as link.agroculturescare cp /data/local/tmp/tomato9_yolo26n_cls_int8_qdq.onnx files/tomato9/
adb shell run-as link.agroculturescare sha256sum files/tomato9/tomato_leaf_gate_v4_yolo26n_cls_fp32.onnx
adb shell run-as link.agroculturescare sha256sum files/tomato9/tomato9_yolo26n_cls_int8_qdq.onnx
```

Expected SHA-256 values:

- Gate: `67657bba6ef918578b19c7d41221740e30f70639704ba81d43391aca381921e9`.
- Classifier: `7d9e0335e658524b8f74c3e556d18c0e3adbcdfd005f0756113e81c572c160ba`.

The gate output is `[reject, supported]`; softmax is already embedded in the ONNX graph. After the
user presses «ОПРЕДЕЛИТЬ ПО КАМЕРЕ», only the next frame runs the gate; a rejected frame never
reaches the disease classifier and the camera asks the user to aim at a tomato leaf. The preview
 shows a square inside the free area above the scan button, dims its surroundings,
 and uses the square's vertical center for the camera crop. The status card stays above the button.
Debug builds also keep the last scan's two lossless model crops in app-private `cacheDir` as
`scan-last-gate.png` (160x160) and `scan-last-classifier.png` (224x224). Each press replaces them;
release builds do not save camera images.
The app verifies the frozen gate SHA-256 before creating its ONNX Runtime session.
The class confidence threshold is `0.90`; `healthy` and lower-confidence results are shown separately
and do not start the disease RAG flow. A confident disease prediction is **only an experimental
candidate on the camera screen**: automatic diagnosis/RAG is paused in both debug and release builds
until the classifier passes real-image and unsupported-disease validation. The existing event/RAG
path is exercised by an explicit opt-in in tests; manual diagnosis through `?` remains available.
A high softmax score is not an out-of-distribution check. On a live POCO camera an ordinary non-leaf
frame scored 100% as Yellow Leaf Curl Virus before the leaf gate was introduced; the gate does not
reject unsupported tomato diseases.
On seven unlabelled phone photos of tomato leaves (`model/photo/`), the gate accepted all seven;
the classifier emitted late blight for five (confidence 0.9528–0.9992) and uncertain for two.
Healthy probabilities were below 0.0003 for every photo. There is no verified ground truth for
these photos, so these numbers measure pipeline behavior, not diagnosis accuracy.

The exported gate carries Ultralytics `AGPL-3.0` metadata. A closed commercial release needs AGPL
compliance or an applicable Ultralytics Enterprise license before distributing the model.

The FP32/INT8 decision was measured on a POCO F3 with ONNX Runtime 1.29.0 over 27 reference inputs.
Both variants produced 27/27 matching top-1 predictions. INT8 is 1.66 MiB instead of 5.89 MiB and
reduced warm mean inference from 7.54 ms to 6.70 ms (50 runs). Its maximum probability difference
from FP32 was 0.00179. Android JPEG decode/resize also kept 27/27 top-1 predictions; its maximum
INT8 output difference from the exported reference was 0.00107.

`TomatoClassifierBenchmarkProbeTest` reproduces the model comparison from files in the shared test
app's `filesDir/tomato9`. `OnnxLeafDetectorDeviceTest` verifies the selected production detector in
the scan test app's same relative directory. `OnnxTomatoLeafGateDeviceTest` verifies all 15 exported
gate references and its warm mean latency. It expects the gate reference JSON and images under
`filesDir/tomato9/leaf_gate_v4` in the scan test app; without manually delivered artifacts the test
is skipped.

`GatedReferenceFlowDeviceTest` runs the actual gate and classifier on frozen healthy/late-blight
JPEGs: healthy produces no RAG effect, and the default disease state stays on the camera screen
without an effect. An explicit test-only opt-in checks that late blight can still produce one query.
`StepFlowProbeTest.diagnosesClassifierLateBlightLocally` then runs that exact label through the
bundled Markdown, QueryBuilder, ONNX embedder, ObjectBox, and Gemma in the shared test app. On the
POCO F3 the correct entry ranked first and Gemma answered in 43.9 seconds (excluding setup).
These linked tests validate the components; a supported disease from a live CameraX frame still
needs a separate on-device UI test.

### On-device embeddings (ONNX)

`:rag:domain` uses ONNX Runtime with `intfloat/multilingual-e5-small` for on-device text embeddings
(100+ languages, including Russian — replaced `all-MiniLM-L6-v2`, whose tokenizer had zero
Cyrillic tokens and couldn't do semantic search on Russian text at all). Both files are gitignored,
but they are delivered differently:

- **Model** (118 MB) — [model_quantized.onnx](https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/onnx/model_quantized.onnx),
  pushed to the device by hand like Gemma and the reranker:
  ```sh
  adb push model_quantized.onnx /data/local/tmp/
  adb shell run-as link.agroculturescare cp /data/local/tmp/model_quantized.onnx /data/data/link.agroculturescare/files/
  adb shell rm /data/local/tmp/model_quantized.onnx
  ```
  For instrumented tests the target is the test app: `run-as link.agroculturescare.shared.test`.
- **Tokenizer** (17 MB) — [tokenizer.json](https://huggingface.co/intfloat/multilingual-e5-small/resolve/main/tokenizer.json)
  → `rag/domain/src/androidMain/assets/tokenizer.json`, and it stays in `assets`.

The split is not inconsistency. The model was the one being stored twice: ONNX Runtime needs a file
path (reading 118 MB into a `ByteArray` crashed the app with `OutOfMemoryError`), so it had to be
unpacked from the APK into `filesDir` anyway — 83.5 MB compressed inside the APK plus 118 MB beside
it. Measured A/B on the same commit, moving it out cuts **the app APK from 439.3 MB to 355.7 MB and
the test APK from 432.7 MB to 349.1 MB**. The tokenizer is streamed straight into a string, so it
is never duplicated, it costs 4.3 MB compressed, both the embedder *and* the reranker need it, and
a host test reads it from that exact path (`RerankerTokenizerFidelityTest`) — making it manual
would put two components behind a third manual step and break the only tokenizer check that runs
without a device.

The in-app HTTP downloader now delivers Gemma, E5, the leaf gate and classifiers from R2.
Protocol edge cases and installation robustness remain follow-up work in the current plan.

The tokenizer is SentencePiece Unigram (XLM-RoBERTa-style), not WordPiece — see
`rag/domain/src/androidMain/kotlin/link/agroculturescare/embeddings/UnigramTokenizer.kt`. E5 models
require prefixing text with `"query: "` or `"passage: "` before embedding — see
`MultilingualE5Embedder.embedQuery`/`embedPassage`.

### Cross-encoder reranker (ONNX)

`:rag:domain` reranks retrieved chunks with **BAAI/bge-reranker-v2-m3**. Unlike the embedder, a
cross-encoder sees the query and the passage *together*, which is what separates two entries of
the same reference book: measured on device, the correct disease scores 0.83 while another
disease from the same book scores 0.013 for the same question.

Use the **int8** build — it is a single self-contained file and 4x smaller than fp32, with no
measurable loss of ranking quality. Measured on the same candidate pool from the real document:
same top-1 on every in-domain query, scores differ by at most 0.12, and the calibrated threshold
moves only from 0.2991 to 0.3026. (The test that produced these numbers was removed once the
decision was made and the reranker was turned off — see docs/rag-cross-contamination.md.)

- [model_int8.onnx](https://huggingface.co/onnx-community/bge-reranker-v2-m3-ONNX/resolve/main/onnx/model_int8.onnx)
  (571 MB) -> `filesDir/reranker/model_int8.onnx`

```sh
PKG=link.agroculturescare
adb shell run-as $PKG mkdir -p files/reranker
adb push model_int8.onnx /data/local/tmp/
adb shell "run-as $PKG cp /data/local/tmp/model_int8.onnx /data/data/$PKG/files/reranker/"
adb shell rm /data/local/tmp/model_int8.onnx
adb shell "run-as $PKG md5sum /data/data/$PKG/files/reranker/model_int8.onnx"  # verify
```

Note the quoting: with `adb shell run-as PKG sh -c 'cat > file'` the redirection is executed by
the *outer* shell (uid `shell`), which cannot write into app storage — the whole command must be
quoted as one argument. `adb shell` also cannot stream a large file through stdin (it truncates
silently), so push to `/data/local/tmp` first and always verify with `md5sum`.

The fp32 build is not needed at all any more — it existed only to pick between the two variants,
and that comparison is done. Kept here in case the choice is ever revisited. It ships as **two**
files whose names must not change — the reference to `model.onnx_data` is recorded inside `model.onnx`, and
ONNX Runtime looks for it next to the model under that exact name:
[model.onnx](https://huggingface.co/onnx-community/bge-reranker-v2-m3-ONNX/resolve/main/onnx/model.onnx)
+ [model.onnx_data](https://huggingface.co/onnx-community/bge-reranker-v2-m3-ONNX/resolve/main/onnx/model.onnx_data)
(2.3 GB total). On an emulator with limited `/data` space, append it in chunks so two full copies
never exist at once (`split -b 512m`, then `cat part >> dest` under `run-as`).

No separate tokenizer is needed: bge-reranker-v2-m3 and multilingual-e5-small share a
byte-identical vocabulary (250002 tokens, same `precompiled_charsmap`, same pair post-processor),
verified by `RerankerTokenizerFidelityTest`, so the reranker reuses the embedder's `tokenizer.json`.

**Off by default.** `RerankAvailability` decides once, from `RERANK_MODE` in `local.properties`
(`AUTO` | `ON` | `OFF`, reaching the app through `BuildConfig` and `ConfigModule` the same way the
Serper key does), the device's total RAM, and whether the model file is present — a missing file is
a normal state, not a build error. The flag lives there rather than in app settings because it is
changed for measurements, not by users, and the app has no settings screen.

```properties
# local.properties
RERANK_MODE=AUTO
``` Measured on a POCO F3 (5.65 GB, Android 13),
Gemma plus the reranker is killed by `lowmemorykiller` (`direct reclaim and thrashing (28%)`),
twice, while Gemma alone runs fine. The 8 GB bar in `AUTO` is *not* a measured value: all that is
measured is that 5.65 GB does not fit.

Retrieval without the reranker is not a degraded fallback — on this corpus it is both faster and
cleaner. `RetrievalModeProbeTest` runs both paths over the same index: without the reranker every
question returns chunks of a single, correct entry in 0.08-0.66 s; with it (before the
`keepLeadingEntry` fix) the same questions pulled in 4-5 different diseases in 4.7-57 s, because
the calibrated threshold admits neighbouring entries and the per-section cap cannot drop them —
they carry a different title, so a different slot.

### On-device LLM (LiteRT-LM)

`shared` uses LiteRT-LM with **Gemma 4 E2B** for on-device text generation. The model (2.59 GB) is
too large for `assets`/git — download
[gemma-4-E2B-it.litertlm](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm)
manually and push it to the app's private storage (not `adb push`-able directly: internal storage
requires `run-as` on a debug build):

```sh
adb push gemma-4-E2B-it.litertlm /data/local/tmp/
adb shell run-as link.agroculturescare cp /data/local/tmp/gemma-4-E2B-it.litertlm /data/data/link.agroculturescare/files/
adb shell rm /data/local/tmp/gemma-4-E2B-it.litertlm
```

For instrumented tests the target is the test app instead: `run-as link.agroculturescare.shared.test`.

**Backend.** `LLM_BACKEND` in `local.properties` (`AUTO` | `CPU` | `GPU`) reaches the app through
`BuildConfig`/`ConfigModule` and the instrumented tests through the generated `TestSecrets` — the
same route as `RERANK_MODE`. Defaults to `AUTO`.

```properties
# local.properties
LLM_BACKEND=AUTO
```

`AUTO` takes the GPU where OpenCL loads and the CPU everywhere else, and falls back to the CPU if
the GPU engine still refuses to start. `CPU` and `GPU` are explicit: **`GPU` never falls back** —
a silent downgrade would make a green GPU run mean nothing, which is exactly what the backend
measurements rest on. `GemmaEngine.backend` reports what actually runs, and the probes print it.

Measured on a POCO F3 (Adreno 650), same weights, `maxNumTokens = 4096`:

| | CPU | GPU |
|---|---|---|
| prefill | 122.5 tok/s | 169–233 tok/s |
| decode | 13.9 tok/s | 13.1–14.1 tok/s |
| time to first token (agent-sized prompt) | 8.4 s | 4.4–6.1 s |
| engine load, warm cache | 1.9 s | 15.5–20.9 s |
| peak PSS (`GemmaSmokeTest`) | 2042 MB | 1874 MB |
| **full eval, 10 questions** | **561 s** | **391 s** |

GPU roughly doubles prefill — which is what an agent loop spends its time on, since every step
re-prefills — and saves ~170 MB. It pays for that with a **13-second-slower engine load that does
not go away**: its `mldrift_weight_cache.bin` stays at 336 bytes, so the weights are re-uploaded on
every start. Over a session that cost is paid once and the prefill win repeats, which is why `AUTO`
prefers the GPU.

**Do not use the `-gpu` model build.** litert-community publishes
`gemma-4-E2B-it-gpu.litertlm` (2.01 GB, text-only, `backend_constraint: gpu_artisan`), and on the
POCO F3 it emits garbage — Devanagari, CJK brackets and word fragments (`<удаफ्राЦена/>`). The GPU
execution path is fine; the build is not. `GpuWeightsProbeTest` separates the two by running one
question through three backend/weights pairs.

**`GPU` needs OpenCL, declared in the manifest.** The emulator has no OpenCL driver at all. A phone
that has one still refuses to load it unless the app declares
`<uses-native-library android:name="libOpenCL.so" android:required="false"/>` — Android 12+
requirement; without it `System.load` reports `not accessible for the namespace "clns-4"` and
LiteRT-LM turns that into a misleading `Can not find OpenCL library on this device`. See
[docs/gpu-backend.md](docs/gpu-backend.md).

### Web search (Serper)

`:web:domain` uses [Serper.dev](https://serper.dev)'s Google Shopping endpoint for `webSearch`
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
Offline HTTP-mapping tests now run in `:web:domain:testAndroidHostTest`; the isolated device
test uses a Ktor MockEngine. The live Serper device test is skipped unless an explicit API key is
passed to the instrumentation runner.

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html)…
