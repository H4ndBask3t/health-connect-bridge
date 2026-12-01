<p align="center"><img src="logo/health-connect-bridge-logo-512-rounded.png" width="128" alt="Health Connect Bridge icon"></p>

# AI Health Connect Bridge

**Let any AI agent log your meals into Android Health Connect.** You tell your assistant what you ate; it writes a tiny
JSON file (or a link); this app puts it into Health Connect, so Samsung Health, Google Fit and every other Health Connect
app show it. No vendor lock-in: ChatGPT-style chat apps, desktop assistants, agent frameworks, MCP tools, scripts or
automation apps all speak the same [open format](spec/SPEC.md).

- **AI-agnostic open format**: one JSON object per day, per-meal totals. [JSON Schema](spec/schema/v1/health-connect-bridge.schema.json), [samples](spec/examples), [zero-dependency validators](tools).
- **Many ways in**: OneDrive, Google Drive, Dropbox, a phone folder, an HTTPS URL (polled in the background), one-tap
  links, the share sheet, or an [intent API](docs/intent-api.md) for other apps.
- **Safe by design**: idempotent upserts (no duplicates), corrections replace the whole day, write-only Health Connect
  access, read-only source access, every input validated, no secrets in the APK. See [SECURITY.md](SECURITY.md).
- **Room for iOS**: the same format is meant for a planned [HealthKit companion](ios/README.md).

> Status: Android app v7.0. Unit-tested (50 JVM tests + spec samples in CI). Sideload it, or build your own.

## How it works

```mermaid
flowchart LR
    subgraph Agents["Any AI agent or tool"]
      A1[Chat assistant]
      A2[Agent framework / MCP]
      A3[Script / automation]
    end
    subgraph Transports
      T1[(OneDrive)]
      T2[(Google Drive)]
      T3[(Dropbox)]
      T4[(Phone folder)]
      T5[(HTTPS URL)]
      T6[/Link · Share · Intent/]
    end
    subgraph Phone["Android phone"]
      B[Health Connect Bridge<br/>validate · dedupe by date+v · upsert]
      HC[(Health Connect)]
      SH[Samsung Health,<br/>Google Fit, ...]
    end
    A1 & A2 & A3 -- "YYYY-MM-DD.json (spec v1)" --> T1 & T2 & T3 & T4 & T5
    A1 & A3 --> T6
    T1 & T2 & T3 & T4 & T5 -- "background sync (WorkManager)" --> B
    T6 -- instant --> B
    B -- NutritionRecord --> HC --> SH
```

Each meal becomes one `NutritionRecord` with `clientRecordId = <prefix>-<date>-<meal>[-n]` and
`clientRecordVersion = v`. A newer `v` replaces the day (changed meals updated, removed meals deleted); an older or equal
`v` is ignored. With several sources active, the highest `v` per day wins.

## The format in 20 seconds

```json
{
  "spec": 1,
  "date": "2026-11-30",
  "v": 1796100000,
  "meals": [
    {"type": "breakfast", "kcal": 182, "protein_g": 37},
    {"type": "lunch", "kcal": 650, "protein_g": 45, "carbs_g": 70, "fat_g": 18, "sodium_mg": 900},
    {"type": "snack", "kcal": 150, "name": "Apple and peanut butter"}
  ]
}
```

`v` = current Unix time (seconds). Omit unknown values (never write 0 for unknown). Sodium is in milligrams.
Full details: [spec/SPEC.md](spec/SPEC.md).

## Quick start (users)

1. **Install** the APK (from Releases or [build your own](#build-and-sign-your-own)) on an Android 9+ phone with Health Connect
   (built in on Android 14+, otherwise from the Play Store).
2. Open **Health Connect Bridge** → *Grant nutrition write permission*.
3. Pick an **inbox source** (or several):
   - **Phone folder**: *Choose folder…* (any folder; keep it in sync with Syncthing, FolderSync, ...). Works offline.
   - **OneDrive / Google Drive / Dropbox**: connect your account (read-only). These need an app registration in the
     build you install, see [docs/setup](docs/setup).
   - **Web URL**: paste an `https://` URL (optionally with `{date}`) and an optional bearer token.
4. Choose how often to sync (1, 2 or 6 h), allow unrestricted battery for reliable background sync, and tap *Sync now*.
5. **Connect your AI**: paste the [universal instruction block](docs/ai-agents/README.md) into your assistant.

No cloud at all? Ask your assistant for a one-tap link (`hcbridge://import?d=...`) or share its JSON answer to the app.

## Connect any AI

The [universal instruction block](docs/ai-agents/README.md) works with any assistant that follows instructions. It tells
the AI the format, the rules (whole day, fresh `v`, omit unknowns) and one delivery line you choose (drive folder, link,
share, URL or intent). [Per-platform notes](docs/ai-agents/platforms.md) cover chat assistants, agent frameworks / MCP,
and automation tools. Agents with a code tool can self-check with `tools/validate.py` or `tools/validate.mjs`, and
JSON-Schema-aware frameworks can use the schema directly as a tool input schema.

For apps on the phone: [docs/intent-api.md](docs/intent-api.md)
(`am start -a <applicationId>.action.IMPORT -p <applicationId> --es json '{...}'`).

## Build and sign your own

```sh
git clone https://github.com/H4ndBask3t/health-connect-bridge.git
cd health-connect-bridge/android
cp bridge.example.properties bridge.local.properties   # gitignored: your applicationId, label, OAuth IDs, signing
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Everything that identifies *your* build lives in `bridge.local.properties` (or `-P` / env vars): `applicationId`,
app label, Microsoft client ID and signature hash, Dropbox app key, default folders, link scheme, record-id prefix and
signing. Nothing personal or secret is in the source. Release signing: [docs/setup/signing.md](docs/setup/signing.md).

### Register your own cloud apps (all free, no secrets in the APK)

| Source | Guide | What goes in the build |
|---|---|---|
| OneDrive (personal Microsoft account) | [docs/setup/microsoft.md](docs/setup/microsoft.md) | `bridge.msal.clientId`, `bridge.msal.signatureHash` |
| Google Drive | [docs/setup/google.md](docs/setup/google.md) | nothing (Android OAuth client = package + SHA-1) |
| Dropbox | [docs/setup/dropbox.md](docs/setup/dropbox.md) | `bridge.dropbox.appKey` (PKCE, no app secret) |
| Web URL | [docs/setup/web-url.md](docs/setup/web-url.md) | nothing |
| Phone folder, links, share, intents | – | nothing |

## Repository layout

```
android/   the Android app (Kotlin, Gradle); config template: android/bridge.example.properties
spec/      SPEC.md, JSON Schema (v1), valid + invalid samples
tools/     validate.py, validate.mjs (zero-dependency), check-examples.sh
docs/      ai-agents/ (universal instructions, platform notes), intent-api.md, setup/ (OAuth apps, signing, web URL)
ios/       plan for the HealthKit companion (same spec)
logo/      icon sources (SVG) and generator
```

## Privacy

The app talks only to the sources you enable and to Health Connect on the device. No analytics, no server of ours.
It writes nutrition only and never reads health data. Your AI provider sees what you tell it; choose accordingly.

## License

[MIT](LICENSE) © 2026 Randhier Ramharakh. Health Connect, Samsung Health, OneDrive, Google Drive and Dropbox are
trademarks of their respective owners; this project is not affiliated with them.
