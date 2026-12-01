# Intent API (Android)

Other apps on the phone (automation tools, terminal apps, AI apps, your own app) can hand a day or a bundle directly
to Health Connect Bridge. `<applicationId>` is the installed app's id: the public build uses
`io.github.h4ndbask3t.healthconnectbridge`; forks use their own (shown on the app's setup screen, section 4).

## Explicit import

| | |
|---|---|
| Action | `<applicationId>.action.IMPORT` |
| Package | `<applicationId>` (set it, so the intent is explicit) |
| Payload, one of | String extra `json` (a day, a bundle, a one-tap link or bare base64url) · `android.intent.extra.TEXT` · data URI or `android.intent.extra.STREAM` = a `content://` URI you granted read access to (`FLAG_GRANT_READ_URI_PERMISSION`) |
| Result | With `startActivityForResult`: `RESULT_OK` or `RESULT_CANCELED`, extras `status` (`ok` / `error` / `cancelled`), `message` (human-readable), `written` (number of days written) |

Every import is fully validated (spec v1) and size-capped (1 MB); `file://`, `http(s)://` and other URI schemes are
refused. The app shows a toast with the outcome; validation errors list the JSON paths.

**Trust setting** (setup screen, section 4): *Ask me every time* (default; a dialog shows the calling app and a summary
of what will be written), *Always allow*, or *Block*. Links and the share sheet are user-initiated and write
immediately unless "Confirm links and shares" is on.

### adb / terminal

```sh
PKG=io.github.h4ndbask3t.healthconnectbridge
am start -a $PKG.action.IMPORT -p $PKG \
  --es json '{"spec":1,"date":"2026-11-30","v":1796100000,"meals":[{"type":"lunch","kcal":640,"protein_g":30}]}'
```

(From a computer: prefix with `adb shell` and quote the JSON for both shells.)

### Tasker-style automation

Action *Send Intent* (or *Start Activity*): Action `<applicationId>.action.IMPORT`, Package `<applicationId>`,
Extra `json:%payload`, Target *Activity*.

### Kotlin

```kotlin
val pkg = "io.github.h4ndbask3t.healthconnectbridge"
val intent = Intent("$pkg.action.IMPORT").setPackage(pkg).putExtra("json", dayJson)
launcher.launch(intent)   // registerForActivityResult(StartActivityForResult()) { r -> r.data?.getStringExtra("message") }
```

## Share sheet

`ACTION_SEND` with type `text/plain` or `application/json`: either `EXTRA_TEXT` (JSON, a link, or chat text that
contains a link or a JSON object, e.g. inside a ```json fence) or `EXTRA_STREAM` with a `content://` URI.

## One-tap links

`hcbridge://import?d=<base64url(compact JSON)>`, padding optional. The older form `...://log?d=` is accepted too.
Make one with `python3 tools/validate.py --link day.json` or `node tools/validate.mjs --link day.json`.
Links have no size limit in theory, but keep them short: most chat apps only make the first ~2,000 characters tappable.
