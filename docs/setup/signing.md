# Building and signing your own APK

Requirements: JDK 17, Android SDK (platform 36), or just Android Studio.

```sh
cd android
cp bridge.example.properties bridge.local.properties   # gitignored; edit applicationId, label, client IDs
./gradlew :app:testDebugUnitTest :app:assembleDebug     # debug APK, signed with your machine's debug key
```

Debug builds work for everything, but OAuth registrations (Microsoft, Google) are bound to the **signing
certificate**: if you reinstall from another machine with a different debug key, sign-in breaks. For a build you keep
using, create one release key and keep it safe (outside the repository):

```sh
keytool -genkeypair -v -keystore ~/keys/health-bridge-release.keystore -alias release \
  -keyalg RSA -keysize 4096 -validity 10000
```

```properties
# bridge.local.properties
bridge.signing.storeFile=/home/you/keys/health-bridge-release.keystore
bridge.signing.keyAlias=release
```

```sh
export BRIDGE_SIGNING_PASSWORD='…'        # or enter it via your CI's secret store; never commit it
./gradlew :app:assembleRelease            # app/build/outputs/apk/release/app-release.apk
```

With a keystore configured, debug builds are signed with it too, so the OAuth fingerprints stay the same.

Keep `versionCode` increasing and the same key + `applicationId` to install updates over an existing install.
Changing `bridge.recordIdPrefix` on an existing install means days written earlier are no longer updated in place.

**Never commit** keystores, their passwords, `bridge.local.properties` or `local.properties` (all in `.gitignore`).
