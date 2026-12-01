# Dropbox source: create your own Dropbox app

OAuth 2 **code flow with PKCE**: the APK contains only the app key (public), never an app secret.

1. [Dropbox App Console](https://www.dropbox.com/developers/apps) → **Create app**.
   - API: *Scoped access*. Access type: **Full Dropbox** (so the phone can read the folder your AI agent writes to;
     an *App folder* app could only see its own folder).
   - Name: anything unique.
2. **Permissions** tab: tick `files.metadata.read` and `files.content.read` → Submit. (Nothing with *write*.)
3. **Settings** tab → *OAuth 2 → Redirect URIs* → add exactly `<applicationId>://dropbox-auth`
   (e.g. `io.github.h4ndbask3t.healthconnectbridge://dropbox-auth`).
4. Copy the **App key** (not the secret) into `android/bridge.local.properties`:
   ```properties
   bridge.dropbox.appKey=<App key>
   ```
5. Build, install, open the app → Dropbox → *Connect Dropbox*. Approve in the browser; you're sent back to the app.
   The refresh token is stored encrypted with an Android Keystore key and never leaves the phone.

While the app is in *Development* status only you and a limited number of linked users can connect; that's fine for
personal use. Default inbox: `/HealthBridge/inbox` (changeable in the app). Your agent writes there with its own Dropbox
access (`files/upload`, `mode: overwrite`).
