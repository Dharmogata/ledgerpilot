# LedgerPilot

A native Android finance agent for insurance and everyday money: it watches your policies and card
payments **on the phone** and tells you what needs doing (a policy about to lapse, a payment that
looks charged twice, a category running hot), always with the reason. Then it helps you do it:
renew, file a claim, or fix a category.

Kotlin · Jetpack Compose · Coroutines & Flow · Room · WorkManager · Retrofit · TensorFlow Lite

| Agent feed | Sorting a payment | Renewing | Claim, step 2 |
|---|---|---|---|
| ![](docs/screenshots/1-agent.png) | ![](docs/screenshots/2-categorise.png) | ![](docs/screenshots/3-confirm-renewal.png) | ![](docs/screenshots/5-claim-details.png) |

> **Status: a portfolio project, not a shipped product.** It runs against a built-in fake backend,
> has no users and is not on the Play Store. Everything below describes what the code does and how it
> was checked; nothing here is a claim about production impact.

## Try it

Download `app-release.apk` from the latest [CI run](../../actions) or build it:

```bash
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest      # 38 JVM tests, including Robolectric UI flows
```

Settings → *Developer: simulated network* switches the fake server between **Normal**, **Slow**
(2.5 s), **Flaky** (35% 503s) and **Offline**, to see every loading, retry and offline path.

## What it does

**The agent** (`agent/InsightEngine.kt`) is a pure function over the user's own data. It is not
a chatbot and does not call a language model. Each rule is something a careful adviser would check,
and each result carries a `why` with the actual numbers:

| Rule | Example |
|---|---|
| Policy that doesn't auto-renew ends within 30 days (urgent in the last 7) | *Car insurance ends in 12 days. Renewing now costs ₩712,000…* |
| Lapsed policy | *Cover ended on Nov 23. Anything that happens now is not insured.* |
| Same amount, same merchant, within 24 h | *Two charges of ₩38,900 8 minutes apart on Nov 24.* |
| Month-to-date spending vs the last three months, **prorated to the same day** | *₩592,000 so far, against a usual ₩99,224 by day 26.* |
| Unfinished claim, failed renewal, payments with no category | *You stopped at step 2 of 3. Your answers are saved on this phone.* |

Dismissed insights stay dismissed until the situation changes, because the id includes the policy
period or the transaction ids.

**On-device categorisation** (`ml/`). Card lines are sorted on the phone, in this order of trust:

1. the user's own earlier choice for that merchant (it applies to past and future lines),
2. a list of well-known brands,
3. a small TensorFlow Lite model (133 KB), **only above a calibrated confidence threshold**,
4. otherwise "Uncategorised", and the agent asks the user.

The UI always says which one applied ("Dining · suggested (82% sure)"), so a model guess never reads
as fact. Model training, calibration and the honest numbers are in [`ml/REPORT.md`](ml/REPORT.md).
The short version: on unseen local shops with a descriptive word ("햇살약국", "bluestar cafe") it
answers 92% of the time and is right 91% of those times. On bare brand names it has never seen it
is weak (66%), and that is why it comes third in the order, not first.

**Renewals that cannot charge twice.** Tapping *Renew* shows the amount and asks for confirmation.
The renewal then goes into a Room **outbox** with one idempotency key, and a WorkManager job sends it
when there is a network (exponential backoff). A retry after a timeout, a double tap, the process
dying mid-send, or a flaky network all end in **exactly one charge**. The server answers a repeated
key from its record. Tests cover each of these.

**A claim you can't lose.** Three steps, validated per step: the incident date must fall inside the
policy's cover, and the description needs enough detail. The draft is written to Room on every
keystroke through a conflated channel, and its id is kept in `SavedStateHandle`. If the process is
killed, the draft comes back. Submission uses the draft's own idempotency key, and an offline failure
keeps the draft with a retry.

**Offline first.** Screens observe Room; refresh writes through. A failed refresh never hides saved
data: a banner says why and how old the data is. Loading, empty, error and offline states are
separate on every screen.

## Architecture

```mermaid
flowchart LR
  subgraph UI[Compose UI]
    A[Agent] --- P[Policies] --- T[Activity] --- C[Claim wizard] --- S[Settings]
  end
  UI -->|StateFlow| VM[ViewModels]
  VM --> R[Repositories]
  R -->|Flow| DB[(Room)]
  R --> API[Retrofit LedgerApi]
  API --> FI[FakeBackendInterceptor<br/>normal / slow / flaky / offline]
  FI --> FS[FakeLedgerServer<br/>idempotent, validates, persists]
  R --> CAT[Categorizer]
  CAT --> TFL[TFLite model]
  VM --> IE[InsightEngine<br/>pure rules]
  W[WorkManager] -->|outbox| API
  W -->|reminders| N[Notifications → deep link]
```

- **Single module, hand-written DI** (`AppContainer`). At this size Hilt would add build time and
  indirection without removing much; tests build the same graph with fakes (`TestApp`).
- **Unidirectional data flow:** Room → `Flow` → `combine` → `StateFlow<UiState>` → stateless
  composables. One-off messages go through a `Channel`.
- **Work off the main thread:** the model is loaded lazily on the IO dispatcher. I caught it loading
  on the main thread in logcat and fixed it. The fake server's state file is also first read on
  OkHttp's thread.
- **Release build:** R8 with shrinking. The `.tflite` file is stored uncompressed so it can be
  memory-mapped.

## How it was checked

- **38 JVM tests** (`./gradlew testDebugUnitTest`):
  - the insight rules;
  - Python/Kotlin feature parity against a golden file written by the training script;
  - idempotency under offline and flaky networks;
  - claim drafts surviving a new ViewModel (process death);
  - discard racing a pending save;
  - Robolectric flows driving the real `MainActivity`: renew with confirmation, file a claim, sort a payment.
- **On an Android 15 emulator, release build:**
  - renewed while *Offline*, switched back to *Normal*, and the outbox sent it about 10 s later
    (the policy moved from 12 to 377 days left);
  - killed the process mid-claim (`am kill`), and the draft came back with its step, text and amount;
  - submitted a claim and got a reference;
  - sorted a payment through the bottom sheet with real touches.
- **Bugs found that way and fixed:**
  - the model loaded on the main thread;
  - the cursor jumped inside the amount field;
  - a payment-gateway prefix hid the merchant name.

## What it does not do

- No real backend, accounts or payments. `FakeLedgerServer` stands in, and its data is generated.
- The model's training data is synthetic (see `ml/REPORT.md`); there are no claims about real statements.
- After a process kill the **navigation stack** is not restored on API 35 in my test. The draft is,
  and the agent offers *Continue claim*.
- No instrumented (on-device) test suite yet; the device checks above were done by hand.

## Roadmap

1. A real API behind the same `LedgerApi` interface, with auth and certificate pinning.
2. Baseline Profile and a Macrobenchmark for cold start and feed scrolling.
3. Instrumented tests on CI with a Gradle-managed device.
4. Retrain the categoriser on consented real data, and track accuracy per category over time.
5. Korean localisation (the app is English-only for now).

## How this was built

I designed and directed this project and built it with an AI coding assistant (Claude Code). I made
the product and architecture decisions and reviewed the code. I ran it on an emulator and decided
what to fix. Parts of the implementation were AI-generated.

## Licence

MIT. Icons are Material Icons (Apache 2.0).
