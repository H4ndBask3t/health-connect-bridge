# iOS companion (planned): HealthKit

Health Connect is Android-only. On iPhone the equivalent store is **Apple Health (HealthKit)**. The plan is a small
SwiftUI app that reads **exactly the same payloads** ([`../spec`](../spec)) and writes them to HealthKit, so an AI agent
needs no changes to support both platforms.

## Mapping (spec v1 → HealthKit)

| Spec | HealthKit |
|---|---|
| meal (one entry) | `HKCorrelation` of type `.food`, start = meal time, end = +30 min, metadata `HKMetadataKeyFoodType` = `name` |
| `kcal` | `HKQuantitySample` `.dietaryEnergyConsumed` (kcal) |
| `protein_g` / `carbs_g` / `fat_g` | `.dietaryProtein` / `.dietaryCarbohydrates` / `.dietaryFatTotal` (g) |
| `fiber_g` / `sugar_g` | `.dietaryFiber` / `.dietarySugar` (g) |
| `sodium_mg` | `.dietarySodium` (mg) |
| `<prefix>-date-type[-n]` + `v` | `HKMetadataKeySyncIdentifier` + `HKMetadataKeySyncVersion` (HealthKit replaces a sample with the same sync identifier and a higher version: the same upsert semantics as Health Connect's clientRecordId/version) |
| meals dropped from a correction | delete this app's samples for that date whose sync identifier is no longer present |

## Transports on iOS

- Inbox folder via the **Files** app / iCloud Drive / OneDrive / Dropbox / Google Drive File Provider (security-scoped
  bookmark to a folder, like Android's folder picker); background refresh with `BGAppRefreshTask` (iOS decides timing).
- One-tap links: `hcbridge://import?d=…` (custom URL scheme) or a Universal Link.
- Share sheet: a Share Extension accepting `public.json` / text.
- Automation: an **App Intent** "Import Health Data" (usable from Shortcuts and Siri), the iOS counterpart of the Android IMPORT intent.

## Practical notes

- HealthKit needs the HealthKit capability and usage strings (`NSHealthUpdateUsageDescription`); write-only, like the Android app.
- Running it on your own iPhone from Xcode is free (re-sign every 7 days); TestFlight / App Store / longer-lived installs
  need an Apple Developer Program membership (99 USD/year).
- Structure when it's added: `ios/HealthConnectBridge.xcodeproj`, a Swift package `BridgeCore` (parser + validator mirroring
  `spec/`, unit-tested against `spec/examples` just like the Android tests), and the app + share extension targets.

Contributions welcome, see [`../CONTRIBUTING.md`](../CONTRIBUTING.md).
