# Calmami - Meditation & Wellbeing App Overview

## Project Summary
**Calmami** is a Kotlin-based Android application built with **Jetpack Compose** and **Material Design**. It's a mindfulness/meditation app that helps users track meditation sessions and heart rate (BPM). The app features a clean dark-themed UI with purple accent colors and provides navigation between meditation timers, BPM tracking, and settings.

---

## Tech Stack

### Core
- **Language**: Kotlin 2.2.10
- **Build**: Gradle 9.4.1 (Kotlin DSL)
- **Min SDK**: Not explicitly set (default Compose minimal)
- **Target SDK**: Not explicitly set
- **Compile SDK**: Not explicitly set (uses platform default)

### Architecture
- **Pattern**: Activity-based with Compose UI
- **State**: Manual UI state management (no ViewModel observed in code review)
- **Networking**: Retrofit 2.11.0 (present in dependencies, may be used for future features)
- **Dependency Injection**: Manual (no Hilt/Dagger observed)

### UI Framework
- **Primary**: Jetpack Compose (Material3) with custom theming
- **Legacy**: XML layouts + ConstraintLayout for traditional UI screens
- **Animations**: Custom fade/slide transitions between activities

### Key Libraries
| Library | Version | Purpose |
|---------|---------|---------|
| `androidx.compose.material3` | 2026.02.01 (BOM) | Modern Material3 Compose UI |
| `com.google.android.material:material` | 1.12.0 | Material Components |
| `com.squareup.retrofit2:retrofit` | 2.11.0 | REST API client |
| `com.squareup.retrofit2:converter-gson` | — | Gson converter for Retrofit |
| `androidx.activity:activity-compose` | 1.8.0 | Activity-compose integration |
| `com.github.yuyakaido:cardstackview` | 2.3.4 | Tinder-style card stack (unused?) |
| `com.github.eightbitlab:blurview` | 1.6.6 | Blur background effects |

---

## Project Structure

```
Calmami/
├── app/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/com/calmami/
│   │   │   │   ├── MainActivity.kt          # Main hub with 3 nav buttons
│   │   │   │   ├── MeditateActivity.kt        # Meditation timer screen
│   │   │   │   ├── ui/theme/
│   │   │   │   │   ├── Theme.kt              # Material3 theme (dynamic colors)
│   │   │   │   │   ├── Color.kt              # Purple/Pink color palette
│   │   │   │   │   └── Type.kt               # Typography definitions
│   │   │   │   ├── MainActivity.xml           # ConstraintLayout UI
│   │   │   │   ├── AndroidManifest.xml        # Activity declarations
│   │   │   │   └── res/
│   │   │   │       ├── layout/               # XML layouts
│   │   │   │       ├── drawable/             # Icons (heart, meditation, settings)
│   │   │   │       ├── anim/                 # Fade/slide animations
│   │   │   │       └── values/               # strings, colors, themes
│   │   │   └── androidTest/                  # Instrumented tests
│   │   └── build.gradle.kts
│   └── build.gradle.kts
├── gradle/
│   └── libs.versions.toml                    # Version catalog
├── build.gradle.kts                          # Root build (plugins only)
├── settings.gradle.kts                       # Project config + repositories
├── gradle.properties                         # JVM args, config cache
└── gradlew / gradlew.bat
```

---

## Activities & Navigation Flow

```
┌─────────────┐
│ MainActivity │◄─────────────────────┐
└──────┬──────┘                      │
       │                               │
  ┌────┴────┐              ┌────────┴────────┐
  ▼         ▼              ▼                   ▼
Meditate  BPM              (Settings - not UI) Settings
Activity  Activity
```

| Activity | Purpose | Key Features |
|----------|---------|--------------|
| **MainActivity** | App entry point | 3 ImageButtons: Meditate, BPM, Settings |
| **MeditateActivity** | Meditation timer | Timer functionality, start/stop, session tracking |

**Navigation**: All transitions use custom fade animations (`R.anim.fade_in/out`)

MainActivity.xml contains a ConstraintLayout with:
- Title text ("Battito" / "BPM")
- Large numeric display (heart rate: 120 BPM)
- Bottom navigation bar with 3 buttons:
  - **Meditate** → Opens MeditateActivity
  - **BPM** → Toggles/Shows BPM tracking
  - **Settings** → Placeholder (no explicit intent found)

---

## UI Theming (Compose)

**Theme.kt** - `CalmamiTheme` composable:
- Dynamic colors on Android 12+ (`dynamicDarkColorScheme` / `dynamicLightColorScheme`)
- Fallback custom scheme: Purple primary, PurpleGrey secondary, Pink tertiary
- Purple80: `#FFD0BCFF` (light primary)
- PurpleGrey80: `#FFCCC2DC` (light secondary)
- Pink80: `#FFEFB8C8` (light tertiary)
- Purple40: `#FF6650a4` (dark primary)
- PurpleGrey40: `#FF625b71` (dark secondary)
- Pink40: `#FF7D5260` (dark tertiary)

**Color.kt**: Custom Compose Color definitions for light/dark themes.

**Typography.kt**: `Typography` with `bodyLarge` (16.sp, 24.sp lineHeight) and placeholder styles.

---

## XML Layout (MainActivity)

```xml
<androidx.constraintlayout.widget.ConstraintLayout>
    <TextView      title="Battito (BPM)"     textSize=40sp     color=#AA000000/>
    <TextView      display="120"          textSize=200sp    color=@color/black/>
    <FrameLayout   navBar              bg=@drawable/bg_nav_bar
                     android:elevation=12dp>
        <LinearLayout>
            <ImageButton  medBtn     src=@drawable/meditation_icon  cornerRadius=20dp/>
            <ImageButton  bpmBtn     src=@drawable/heart          cornerRadius=20dp/>
            <ImageButton  settBtn    src=@drawable/settings       cornerRadius=20dp/>
        </LinearLayout>
    </FrameLayout>
</androidx.constraintlayout.widget.ConstraintLayout>
```

- Background color: `#B7F00000` (semi-transparent amber/overlay)
- Navigation bar: 30dp bottom margin, 70dp height, 12dp elevation
- Buttons: 70×50dp, cornerRadius 20dp, with stroke styling

---

## Known Issues / Technical Debt

1. **No ViewModel/LiveData** - All logic in Activities, hard to test
2. **Mixed UI paradigms** - Compose theme but XML layouts for main screen
3. **Retrofit present but unused** - Dependency declared but no API calls visible
4. **No persistent storage observed** - Session data not seen in code review
5. **Hardcoded UI values** - Colors, dimensions embedded in XML
6. **No accessibility content** - Missing contentDescription on ImageButtons
7. **Background color** `#B7F00000` appears to be an overlay/effect but may not render as intended

---

## Build & Run

```bash
# Debug build
./gradlew assembleDebug

# Install on connected device
./gradlew installDebug

# Run tests
./gradlew test
```

**Requirements**: Android SDK, JDK 11+ (managed by Foojay toolchain from gradle.properties)

---

## API Integration (Retrofit)

Retrofit 2.11.0 is declared in `libs.versions.toml` but **no API interface or instance** was found in the codebase. May be intended for:
- Future features (cloud sync, progress tracking)
- Backend not yet implemented
- Placeholder for upcoming functionality

---

## Backend Expectations

No backend API integration observed in current code. Retrofit dependency present but unused. May connect to a future meditation tracking service or cloud sync feature.

---

*Generated from repository inspection on 2025-11-29*