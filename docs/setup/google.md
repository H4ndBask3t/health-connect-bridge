# Google Drive source: create your own Google Cloud OAuth client

The phone uses Google Play services' AuthorizationClient with the read-only scope
`https://www.googleapis.com/auth/drive.readonly` (needed because `drive.file` can't see files another client, i.e.
your AI agent, created). No client secret is in the app.

1. [Google Cloud console](https://console.cloud.google.com) → create a project (free).
2. **APIs & Services → Library → Google Drive API → Enable.**
3. **OAuth consent screen** (Google Auth Platform): User type *External*, app name, your email as support and developer
   contact. **Audience → Test users → add the Google account(s) you'll connect.** Testing mode is fine for personal use
   (refresh tokens for restricted scopes may expire after 7 days in testing; publishing removes that but needs Google's
   verification for `drive.readonly`).
4. **Data access → Add scope** `.../auth/drive.readonly`.
5. **Clients → Create client → Android**: package name = your `bridge.applicationId`, SHA-1 = your signing certificate's
   SHA-1 (`keytool -list -v -keystore <your.keystore> -alias <alias>`). Create.
6. Nothing to put in the build: Play services matches package + SHA-1. Install, open the app → *Connect Google Drive*.

Status 10 / `DEVELOPER_ERROR` when connecting = step 5 is missing or the SHA-1 / package doesn't match the installed APK.

Inbox folder: a path from *My Drive* (default `HealthBridge/inbox`), `id:<folderId>`, or a folder link. Using the folder
ID is the most robust and also works for shared folders.
