<p align="center">
  <img src="docs/images/logo.png" width="192" alt="OptiDroid App Icon"/>
</p>

<h1 align="center">Galaxy OptiDroid</h1>

<p align="center">
  <strong>Supercharge your Android device performance — one tap at a time.</strong>
</p>

<p align="center">
  <a href="#features">Features</a> •
  <a href="#screenshots">Screenshots</a> •
  <a href="#how-it-works">How It Works</a> •
  <a href="#getting-started">Getting Started</a> •
  <a href="#architecture">Architecture</a> •
  <a href="#tech-stack">Tech Stack</a> •
  <a href="#building">Building</a> •
  <a href="#contributing">Contributing</a> •
  <a href="#license">License</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-2.3-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin"/>
  <img src="https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?logo=jetpackcompose&logoColor=white" alt="Compose"/>
  <img src="https://img.shields.io/badge/Min_SDK-26-brightgreen" alt="Min SDK"/>
  <img src="https://img.shields.io/badge/Target_SDK-37-blue" alt="Target SDK"/>
  <img src="https://img.shields.io/badge/Architecture-MVVM_+_Clean-orange" alt="Architecture"/>
  <img src="https://img.shields.io/badge/License-Apache_2.0-green" alt="License"/>
</p>

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.zfkirke0109.galaxyoptidroid">
    <img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" width="220"/>
  </a>
</p>


---

## ✨ What is OptiDroid?

**Galaxy OptiDroid** is a modern Android app that optimizes the ART (Android Runtime) compilation of every installed app on your device. It leverages `dex2oat` — Android's ahead-of-time compiler — to re-compile apps with aggressive optimization profiles, resulting in **faster app launches**, **smoother scrolling**, and **better overall performance**.

> Think of it as defragmenting your phone's app layer — apps run native-speed code instead of interpreted bytecode.

---

## 🚀 Features

### 🔍 Smart Analysis
- **Pre-scan all installed apps** to determine which need optimization
- **Intelligent skip logic** — already-optimized and recently compiled apps are skipped
- **Detailed per-app compilation status** including compiler filter, timestamps, and OAT file presence

### ⚡ One-Tap Optimization
- **Batch optimization** of all apps that need it
- **Real-time progress tracking** with per-app status
- **Live activity feed** showing optimization logs as they happen
- **Background execution** via WorkManager with foreground notification

### 🎛️ Configurable Optimization Modes
| Mode | Description | Best For |
|------|-------------|----------|
| `speed-profile` | Profile-guided compilation — optimizes hot code paths | Daily use, balanced |
| `speed` (Full) | Aggressively compiles everything ahead-of-time | Maximum performance |

### 🔐 Privileged Access via Shizuku
- **No root required** — uses [Shizuku](https://shizuku.rikka.app/) for privileged shell access
- **Guided setup wizard** walks you through enabling Shizuku step by step
- **Automatic permission handling** with clear status indicators

### 🎨 Beautiful Material 3 UI
- **Material Design 3 Expressive** with dynamic color theming
- **Smooth 60fps animations** on all state transitions
- **Dark mode support** out of the box
- **Localization ready** (English & Italian)

---

## 📱 Screenshots

> *Coming soon — PRs welcome!*

<!-- 
<p align="center">
  <img src="docs/screenshots/shizuku_setup.png" width="250"/>
  <img src="docs/screenshots/dashboard.png" width="250"/>
  <img src="docs/screenshots/settings.png" width="250"/>
</p>
-->

---

## 🧠 How It Works

```
┌─────────────────────────────────────────────────────────┐
│  1. Setup    │  Enable Shizuku for privileged access     │
├──────────────┼───────────────────────────────────────────┤
│  2. Analyze  │  Scan all apps → find what needs work     │
├──────────────┼───────────────────────────────────────────┤
│  3. Optimize │  Run `cmd package compile` on each app    │
├──────────────┼───────────────────────────────────────────┤
│  4. Enjoy    │  Faster launches & smoother performance   │
└─────────────────────────────────────────────────────────┘
```

Under the hood, OptiDroid:

1. **Connects** to a privileged shell via Shizuku (or wireless ADB)
2. **Analyzes** every installed package's compilation status using `dumpsys package` and OAT file metadata
3. **Filters** out apps that are already optimized, system apps, or recently compiled
4. **Executes** `cmd package compile -m <mode> -f <package>` for each app that needs optimization
5. **Streams** real-time progress and logs back to the UI via `StateFlow`

---

## 🏁 Getting Started

### Prerequisites

| Requirement | Details |
|-------------|---------|
| **Android Device** | Android 8.0+ (API 26) |
| **Shizuku** | Install from [Google Play](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) or [GitHub](https://github.com/RikkaApps/Shizuku) |
| **ADB** (for Shizuku) | One-time setup via `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh` |

### Quick Start

1. **Install Shizuku** and start the Shizuku service
2. **Install OptiDroid** (build from source or grab a release)
3. **Grant permission** — OptiDroid will guide you through the Shizuku setup
4. **Tap Analyze** to scan your apps
5. **Tap Optimize** and watch the magic happen ✨

---

## 🏗️ Architecture

OptiDroid follows **Clean Architecture** with **MVVM + Unidirectional Data Flow (UDF)**.

```
┌──────────────────────────────────────────────────────────┐
│                    Presentation Layer                      │
│  ┌──────────────┐  ┌───────────┐  ┌───────────────────┐  │
│  │  Composables  │←─│ ViewModels│←─│ UiModels/UiState  │  │
│  │  (Screens)    │──│ (State +  │  │ (Immutable)       │  │
│  │               │  │  Events)  │  │                   │  │
│  └──────────────┘  └─────┬─────┘  └───────────────────┘  │
│                          │                                 │
├──────────────────────────┼─────────────────────────────────┤
│                    Domain Layer (Pure Kotlin)               │
│  ┌──────────────┐  ┌─────┴─────┐  ┌───────────────────┐  │
│  │  Use Cases    │  │Repository │  │  Domain Models     │  │
│  │  (invoke())   │  │Interfaces │  │  (Entities)        │  │
│  └──────────────┘  └─────┬─────┘  └───────────────────┘  │
│                          │                                 │
├──────────────────────────┼─────────────────────────────────┤
│                    Data Layer                               │
│  ┌──────────────┐  ┌─────┴─────┐  ┌───────────────────┐  │
│  │  Repository   │  │   Data    │  │  Shizuku / ADB    │  │
│  │  Impls        │  │  Sources  │  │  Shell Clients    │  │
│  └──────────────┘  └───────────┘  └───────────────────┘  │
└──────────────────────────────────────────────────────────┘
```

### Project Structure

```
com.tony.appbooster/
├── 📂 data/              # Repository implementations, shell clients
│   ├── client/           # ADB & Shizuku shell client implementations
│   ├── repository/       # Concrete repository classes
│   └── scheduler/        # WorkManager schedulers
├── 📂 domain/            # Pure Kotlin — zero Android dependencies
│   ├── client/           # Shell client interfaces
│   ├── model/            # Domain entities (Progress, Analysis, Config)
│   ├── repository/       # Repository contracts
│   ├── scheduler/        # Work scheduler interfaces
│   └── usecase/          # Business logic (Analyze, Optimize, Connect)
├── 📂 presentation/      # UI layer (Compose + ViewModels)
│   ├── navigation/       # Navigation graph & Screen definitions
│   ├── screen/           # Composable screens (Dashboard, Settings, Shizuku)
│   ├── ui/               # Theme, components, design system
│   ├── viewmodel/        # ViewModels + UiModels
│   └── worker/           # WorkManager workers for background optimization
└── 📂 di/                # Hilt dependency injection modules
```

The installed Android package ID is `com.zfkirke0109.galaxyoptidroid`. The Kotlin source namespace remains `com.tony.appbooster` to avoid a large mechanical package move unrelated to release behavior.

---

## 🛠️ Tech Stack

| Category | Technology |
|----------|------------|
| **Language** | Kotlin 2.3 |
| **UI Framework** | Jetpack Compose + Material 3 Expressive |
| **Architecture** | MVVM + Clean Architecture + UDF |
| **DI** | Hilt (constructor injection) |
| **Async** | Coroutines + StateFlow / SharedFlow |
| **Navigation** | Navigation Compose |
| **Background Work** | WorkManager with foreground service |
| **Storage** | DataStore Preferences |
| **Shell Access** | Shizuku API |
| **Testing** | JUnit 4, MockK, Turbine |
| **Build System** | Gradle with Version Catalog |

---

## 🔨 Building

### Galaxy S26 Ultra

Version 1.8.0 adds capability-detected ART background priority and a validation
baseline for the SM-S948U on Android 17/One UI 9. Android selects the Oryon ISA,
CPU affinity and compiler thread policy. Older devices retain their supported
command path. See [S26 validation](docs/s26-ultra-validation.md) and
[ART research](docs/s26-ultra-art-research.md).

Version 1.8.1 also rechecks the battery and thermal guard before each package
compile. A batch pauses before starting the next compile if battery falls below
35% or Android reports severe thermal status, retaining completed results.

Version 1.9.0 targets Android 17 (API 37) for One UI 9.5. When Android stops a
running batch, for example at the six-hour daily limit for background data work,
the run pauses with Android's reason instead of showing Canceled; Start with the
same mode resumes it. A resumed run also reports when Android's per-app memory
limit ended the previous attempt. See the One UI 9.5 section of
[S26 validation](docs/s26-ultra-validation.md#one-ui-95-update-check).

### Prerequisites

- **Android Studio Ladybug** (2024.3+) or newer
- **JDK 17+**
- **Android SDK 37**

### Build & Run

```bash
# Clone the repository
git clone https://github.com/yourusername/OptiDroid.git
cd OptiDroid

# Build debug APK
./gradlew assembleDebug

# Install on connected device
./gradlew installDebug

# Run unit tests
./gradlew runUnitTests

# Run all tests (requires connected device)
./gradlew runAllTests
```

### Build Variants

| Variant | Description |
|---------|-------------|
| `debug` | Development build with debugging enabled |
| `release` | Optimized build (ProGuard rules included) |

### GitHub Actions CI

The repository includes a GitHub Actions workflow at `.github/workflows/android-ci.yml` with three jobs:

| Job | Trigger | What it does |
|-----|---------|--------------|
| **Signing secret scan** | Every push & PR | Fails if signing files or local signing properties are tracked |
| **Unit tests** | Every push & PR | Runs `./gradlew runUnitTests` (the existing Gradle task) |
| **Signed release build** | Push to `master`, `main`, or `v*` tags, after tests pass | Builds signed APK + AAB and verifies the APK signature with `apksigner` |
| **Publish GitHub Release** | Push to `v*` tags only | Creates a GitHub Release from recent commit notes and attaches the APK & AAB |

The Android 17 / One UI 9 investigation and device validation scope are documented in
[the September 2026 review](docs/android-17-one-ui-9-review.md).

Release publishing is tag-driven. Push a tag such as `v1.7.0` after on-device validation to publish a GitHub Release.

> **Changelog**: The release workflow generates notes from commits since the previous tag. If no prior tag exists, it uses recent commits for the initial release notes.

Configure these repository secrets:

| Secret | Purpose |
|--------|---------|
| `KEYSTORE_BASE64` | Base64-encoded contents of the release keystore file |
| `KEY_ALIAS` | Alias of the release key inside the keystore |
| `KEY_PASSWORD` | Password for the selected key alias |
| `KEYSTORE_PASSWORD` | Password for the keystore itself |
| `EXPECTED_SIGNER_SHA256` | Expected SHA-256 certificate fingerprint used to reject the wrong key |

All five secrets are **required** for the release & publish jobs. Unit tests still run on every push and PR regardless of secrets.

Signing secrets must stay out of source control. Keep local signing values in `~/.gradle/gradle.properties`, not the tracked root `gradle.properties`. See `docs/s23-ultra-validation.md` for the release APK validation checklist.

---

## 🧪 Testing

OptiDroid uses a modern testing stack with clear naming conventions:

```kotlin
@Test
fun `given apps need optimization when optimize invoked then returns success`()
```

```bash
# Unit tests only (no device needed)
./gradlew runUnitTests

# Instrumented tests (requires device/emulator)
./gradlew runInstrumentedTests

# Full suite
./gradlew runAllTests
```

**Reports** are generated at:
- Unit tests → `app/build/reports/tests/testDebugUnitTest/index.html`
- Instrumented → `app/build/reports/androidTests/connected/debug/index.html`

---

## 🤝 Contributing

Contributions are welcome! Here's how to get started:

1. **Fork** the repository
2. **Create** a feature branch (`git checkout -b feature/amazing-feature`)
3. **Commit** your changes (`git commit -m 'Add amazing feature'`)
4. **Push** to the branch (`git push origin feature/amazing-feature`)
5. **Open** a Pull Request

### 🤖 AI Coding Guidelines — Use Our Copilot Instructions

> **This project ships a [`.github/copilot-instructions.md`](.github/copilot-instructions.md) file tracked in Git.**
>
> If you use **GitHub Copilot, Cursor, JetBrains AI, or any AI-powered coding assistant**, point it to this file. It contains the full architecture rules, documentation standards, Compose patterns, and forbidden practices that keep the codebase clean and consistent.

**How to use it:**

| Tool | Setup |
|------|-------|
| **GitHub Copilot** | Automatically picked up from `.github/copilot-instructions.md` |
| **JetBrains AI** | Add as a custom prompt / instruction file in Settings → AI Assistant |
| **Cursor** | Add to `.cursorrules` or reference in project settings |
| **Other AI tools** | Copy the contents into your assistant's system prompt |

> Following these instructions ensures every contribution matches the project's **Clean Architecture, MVVM + UDF patterns, KDoc standards, and Material 3 Expressive UI** conventions — whether the code is written by a human or generated by AI.

### Guidelines

- Follow the [AI coding guidelines](.github/copilot-instructions.md) for architecture, style, and documentation standards
- Write KDoc for all public APIs
- Include unit tests for new use cases and ViewModels
- Use Material 3 Expressive components with proper animations
- Keep the domain layer free of Android dependencies

---

## 📄 License

```
Copyright 2025 Tony

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```

---

## 🙏 Acknowledgments

- **[Shizuku](https://github.com/RikkaApps/Shizuku)** — Privileged API access without root
- **[Jetpack Compose](https://developer.android.com/jetpack/compose)** — Modern declarative UI
- **[Material Design 3](https://m3.material.io/)** — Design system & components

---

<p align="center">
  Made with ❤️ and Kotlin
</p>

