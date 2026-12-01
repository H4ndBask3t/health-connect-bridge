# Samples

`valid/` must pass and `invalid/` must fail; CI checks both with both validators and the Android unit tests.

| File | Why it's invalid |
|---|---|
| `bad-date.json` | `2026-02-30` is not a real date |
| `bad-time.json` | `time` must be `HH:MM` |
| `bundle-duplicate-dates.json` | two days with the same date |
| `fractional-version.json` | `v` must be a whole number |
| `future-spec-version.json` | `spec: 2` is unknown to v1 readers |
| `missing-kcal.json` | `kcal` is required |
| `negative-kcal.json` | numbers must be ≥ 0 |
| `no-meals.json` | at least one meal |
| `not-an-object.json` | the document must be an object |
| `number-as-string.json` | `"500"` is a string, not a number |
| `too-many-snacks.json` | at most 6 of one meal type |
| `unknown-meal-type.json` | `brunch` is not a meal type |

`valid/2026-11-30.json` is also a correctly named inbox file (`--inbox`).
