# Health Connect Bridge payload format: spec version 1

Status: **stable** (v1). JSON Schema: [`schema/v1/health-connect-bridge.schema.json`](schema/v1/health-connect-bridge.schema.json) (draft 2020-12).
Samples: [`examples/valid`](examples/valid) and [`examples/invalid`](examples/invalid). Validators: [`../tools`](../tools).

The format is deliberately tiny so that **any** AI agent, script or automation tool can produce it
without a library: one JSON object per calendar day with per-meal nutrition totals. The bridge app
turns each meal into one Health Connect `NutritionRecord`; Samsung Health, Google Fit and other
Health Connect apps then show it.

The key words MUST, SHOULD and MAY are used as in RFC 2119.

## 1. Documents

### 1.1 Day document

```json
{
  "spec": 1,
  "date": "2026-11-30",
  "v": 1796100000,
  "source": "my-assistant",
  "meals": [
    {"type": "breakfast", "kcal": 182, "protein_g": 37, "name": "Greek yogurt and berries"},
    {"type": "lunch", "kcal": 210, "protein_g": 19, "carbs_g": 22, "fat_g": 4, "fiber_g": 3, "sodium_mg": 480, "sugar_g": 6},
    {"type": "dinner", "kcal": 1310, "protein_g": 64, "time": "19:15"},
    {"type": "snack", "kcal": 150},
    {"type": "snack", "kcal": 90}
  ]
}
```

| Field | Type | Required | Rule |
|---|---|---|---|
| `spec` | integer | no | Spec major version. MUST be `1` if present. Absent = 1 (files from before the field existed). |
| `date` | string | **yes** | Local calendar date of the meals, `YYYY-MM-DD`, a real date. |
| `v` | integer | strongly recommended | Version of this day: **the current Unix time in seconds** when you generate the file. 0 to 2^53−1. See §3. |
| `source` | string ≤ 64 | no | Free-text name of the writer. Informational only. |
| `meals` | array, 1–24 | **yes** | The **complete** day, one entry per meal. |
| `$schema` | string | no | MAY point to the schema URL. Ignored. |

### 1.2 Meal

| Field | Unit | Required | Range |
|---|---|---|---|
| `type` | `breakfast` \| `lunch` \| `dinner` \| `snack` | **yes** | At most **6 per type** per day. |
| `kcal` | kilocalories | **yes** | 0 – 100 000 |
| `protein_g` | grams | no | 0 – 100 000 |
| `carbs_g` | grams (total carbohydrate) | no | 0 – 100 000 |
| `fat_g` | grams (total fat) | no | 0 – 100 000 |
| `fiber_g` | grams (dietary fiber) | no | 0 – 100 000 |
| `sugar_g` | grams | no | 0 – 100 000 |
| `sodium_mg` | **milligrams** | no | 0 – 100 000 000 |
| `name` | text ≤ 100 | no | Label shown in health apps. |
| `time` | `HH:MM`, 24 h, local | no | Start time. Default: breakfast 07:00, lunch 12:00, dinner 18:30, snack 21:00. |

Rules:

- Numbers MUST be JSON numbers (`500`, not `"500"`), finite and ≥ 0.
- **Leave out anything you don't know. Never write `0` for "unknown"**: `0` means "none". `null` is treated as absent.
- Totals are per meal, not per food item. Several snacks are fine: they are numbered in order (`snack`, `snack-2`, …).
- Each meal becomes a 30-minute record starting at `time` (or the default; repeats of a type are spaced 31 minutes apart).
- Writers MUST use lower-case `type` values. Readers SHOULD accept them case-insensitively and trim spaces (the Android app does).

### 1.3 Bundle (several days at once)

```json
{"spec": 1, "days": [ {day}, {day}, ... ]}
```

1 to 62 day documents with **distinct** dates. A bundle is accepted from a web URL, the share sheet, links and
the IMPORT intent. **Inbox files MUST be a single day** (one file per date, see §2).

## 2. Transports

The same JSON works over every transport. The app is read-only on every source: it never edits, moves or deletes your files.

| Transport | What the agent does |
|---|---|
| **Inbox folder** (OneDrive, Google Drive, Dropbox, phone folder) | Write `YYYY-MM-DD.json` (the day's date) directly in the inbox folder. Only that exact name pattern is read; other files and sub-folders are ignored (so write `*.tmp` and rename if your tool needs atomic writes). Max 1 MB. |
| **Web URL** (HTTPS) | Serve a day or a bundle at a fixed URL, or at a template URL containing `{date}` (fetched for today and the 2 previous days; 404 = nothing yet). Optional bearer token. |
| **One-tap link** | `hcbridge://import?d=<base64url of the compact JSON, padding optional>`. The user taps it in a chat. |
| **Share sheet** | Share the JSON (or text containing the link or a JSON block) to the app. `text/plain` or `application/json`. |
| **Intent API** | `<applicationId>.action.IMPORT` with a `json` string extra or a `content://` URI. See [`../docs/intent-api.md`](../docs/intent-api.md). |

Inbox defaults (changeable in the app): OneDrive `Apps/HealthBridge/inbox`, Google Drive `HealthBridge/inbox`,
Dropbox `/HealthBridge/inbox`. Files for dates more than 45 days old or more than 1 day in the future are ignored.

## 3. Idempotency and corrections

- Each meal's Health Connect `clientRecordId` is `<prefix>-<date>-<type>[-<n>]` (e.g. `hcb-2026-11-30-snack-2`)
  and its `clientRecordVersion` is the day's `v`. Health Connect **upserts** by `clientRecordId`: re-sending the
  same day never creates duplicates.
- A day is written only if its `v` is **higher** than the last `v` written for that date (from any source or import).
  Same or lower `v` = ignored ("already up to date").
- **To correct a day, send the whole corrected day again with a higher `v`** (just use the current Unix time).
  Changed meals are updated in place; meals missing from the correction are **deleted**.
- If `v` is absent the app uses the file's modification time (inbox), `Last-Modified` (web URL) or the current time
  (links, intents). Always including `v` is simpler and safer.
- When several sources deliver the same date, the highest `v` wins. On an exact tie: OneDrive, Google Drive, phone folder, Dropbox, web URL.
- Never reuse an old `v`; never decrease it.

## 4. Validation

Readers MUST reject a document that violates the schema or these rules, and SHOULD report every problem with a JSON path
(e.g. `$.meals[2].kcal: must be between 0 and 100000, got -5`). Rules beyond the JSON Schema:

1. At most 6 meals of the same `type` per day.
2. Dates in a bundle are distinct.
3. Inbox file name = `date` + `.json`; an inbox file is not a bundle.

```sh
python3 tools/validate.py --inbox 2026-11-30.json   # or: node tools/validate.mjs --inbox 2026-11-30.json
python3 tools/validate.py --link day.json           # also prints the one-tap link
```

The Android app shows the same errors (setup screen "Last data problems", and in the import toast/result).

## 5. Versioning and extension points

- `spec` is the **major** version. A reader MUST refuse a major version it doesn't know (the app says "update the app").
- Minor, backward-compatible additions keep `spec: 1`: new **optional** properties only. Readers MUST ignore unknown
  properties (the validators warn about them so typos like `protien_g` are visible). Writers SHOULD NOT invent
  properties; propose them in an issue first.
- **Planned record types** (not implemented yet) will be added as optional top-level arrays next to `meals`, each mapped
  to one Health Connect / HealthKit record type, with the same `date` + `v` idempotency (one clientRecordId scheme per type):

  | Planned key | Health Connect | HealthKit | Sketch |
  |---|---|---|---|
  | `hydration` | `HydrationRecord` | `dietaryWater` | `[{"time":"08:00","ml":250}]` |
  | `weight` | `WeightRecord` | `bodyMass` | `[{"time":"07:00","kg":82.4}]` |
  | `steps` | `StepsRecord` | `stepCount` | `[{"start":"00:00","end":"23:59","count":8500}]` |

  When these land, `meals` becomes optional if another record array is present, and readers that only understand
  nutrition will keep working (they ignore the new keys). Reserved top-level keys: `hydration`, `weight`, `steps`,
  `sleep`, `exercise`, `vitals`, `tz`.
- The format is platform-neutral: the planned iOS companion (see [`../ios/README.md`](../ios/README.md)) reads exactly the same documents.

## 6. Privacy

Payloads contain health data. Agents SHOULD write them only to storage the user controls, SHOULD NOT include names,
emails or other identifiers (none are needed), and the `source` field SHOULD be a generic label.
