# Contributing

Thanks for helping! Issues and pull requests are welcome.

## Ground rules

- **The spec is the contract.** Changes to the payload format start as an issue. Backward-compatible additions are
  optional fields under `spec: 1`; anything breaking needs a new major version. Update **all** of: the schema, `SPEC.md`,
  samples in `spec/examples`, both validators in `tools/`, the Android parser (`Payload.kt`) and its tests.
- **Read-only on sources, write-only on health data.** The app never modifies the user's files and never reads health data.
- **No secrets, no personal data** in commits: no keystores, passwords, tokens, client secrets, personal client IDs,
  emails or real health data in samples. `bridge.local.properties` stays local.
- Keep dependencies minimal (HTTP sources use `HttpURLConnection`; validators are zero-dependency).

## Development

```sh
sh tools/check-examples.sh                       # spec samples vs. both validators
cd android && ./gradlew :app:testDebugUnitTest   # unit tests (pure JVM, no device needed)
./gradlew :app:assembleDebug                     # APK
```

Code style: Kotlin official style, small pure (unit-testable) objects for parsing and rules, Android glue kept thin.
New sources implement `InboxSource` (list + read) and are appended to `SourceId` (order = tie-break priority).

By contributing you agree your contribution is licensed under the MIT License of this repository.
