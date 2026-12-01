# OneDrive source: register your own Microsoft app

The phone reads the inbox with **read-only** delegated `Files.Read` on a **personal** Microsoft account (MSAL, authority
`consumers`). You need your own app registration; it's free.

1. Sign in to the [Microsoft Entra admin center](https://entra.microsoft.com) with a directory you own (a free Azure
   account creates one), **App registrations → New registration**.
   - Name: anything (e.g. *Health Connect Bridge*).
   - Supported account types: **Personal Microsoft accounts only**.
   - No redirect URI yet → **Register**. Copy the **Application (client) ID**.
2. **Authentication → Add a platform → Android**:
   - Package name: your `bridge.applicationId`.
   - Signature hash: the Base64 SHA-1 of your signing certificate:
     `keytool -exportcert -alias <alias> -keystore <your.keystore> | openssl sha1 -binary | openssl base64`
   - Save. (Redirect URI becomes `msauth://<applicationId>/<URL-encoded hash>`; the app generates it.)
3. **API permissions**: Microsoft Graph → Delegated → `Files.Read` (and `offline_access`, `openid`, `profile` are implicit).
4. No client secret: this is a public client.
5. In `android/bridge.local.properties`:
   ```properties
   bridge.msal.clientId=<Application (client) ID>       # optional; users can also paste it in the app
   bridge.msal.signatureHash=<the Base64 hash from step 2, NOT URL-encoded>
   ```
6. Build, install, open the app → OneDrive → *Sign in with Microsoft*.

Your AI agent writes to the same OneDrive with **its own** connector / app registration (with write access); the phone
never needs write permission.

Troubleshooting: *AADSTS50011 redirect URI mismatch* = the signature hash or package name in Entra doesn't match the
installed APK. Debug and release builds must be signed with the same keystore (see [signing.md](signing.md)).
