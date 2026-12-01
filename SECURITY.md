# Security policy

## Reporting a vulnerability

Please **don't open a public issue** for security problems. Use GitHub's *Report a vulnerability* (Security tab →
private vulnerability reporting) on this repository. Include steps to reproduce and the affected version. You'll get an
answer as soon as possible; please allow time for a fix before disclosure.

## Design notes

- **Least privilege.** Health Connect: `WRITE_NUTRITION` only (no read). OneDrive `Files.Read`, Google Drive
  `drive.readonly`, Dropbox `files.metadata.read` + `files.content.read`. No write scope on any source.
- **No embedded secrets.** OneDrive, Google and Dropbox use public-client flows (MSAL, Play services authorization,
  OAuth PKCE). Only public identifiers (client ID / app key) are configured at build time.
- **Secrets at rest.** The Dropbox refresh token and the optional web-URL bearer token are encrypted with an AES-256-GCM
  key held in the Android Keystore; app backup is disabled. Tokens are never logged or shown.
- **Untrusted input.** Every payload from any source, link, share or intent is size-capped (1 MB) and validated against
  the spec before anything is written. The IMPORT intent asks the user by default and can be blocked. Only `content://`
  URIs are read; `file://` and network URIs are refused. The web-URL source is HTTPS-only, refuses credentials in the URL,
  and doesn't follow redirects when a bearer token is set.
- **OAuth redirects.** The Dropbox redirect carries a random `state` that is checked and single-use; PKCE (S256) binds the
  code to this install.
- **Your keys.** Keep your signing keystore and its password outside the repository; CI builds use no signing secrets.

## Supported versions

The latest release on `main`.
