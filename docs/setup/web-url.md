# Web URL source

For agents that can't write to a drive but can publish to the web (your server, a serverless function, a
workflow platform's webhook + storage, a raw file in a private repository via a token, ...).

- **HTTPS only.** No `user:password@` in the URL.
- Fixed URL → returns a day or a bundle. Template URL with `{date}` → fetched for today and the two previous days
  (e.g. `https://example.com/health/{date}.json`); 404 means "no file for that day yet".
- **Optional bearer token**, sent as `Authorization: Bearer <token>`. Stored encrypted (Android Keystore AES-GCM),
  never displayed again, never logged. When a token is set, **redirects are not followed** (so the token can't leak to
  another host).
- Response limit 1 MB. The body is validated like any inbox file; a broken body is reported in the app and nothing is written.
- Change detection: content hash per day, so an unchanged response is not rewritten; `v` still decides what wins.
