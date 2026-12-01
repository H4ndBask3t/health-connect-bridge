# Connecting any AI agent

Health Connect Bridge doesn't care which AI writes the data. Anything that can produce a small JSON file and put it
somewhere the phone can read (or hand it over as a link, a share or an intent) works. Below is **one universal
instruction block**: paste it into your assistant's custom instructions / system prompt / agent config, and fill in
the two placeholders. [`platforms.md`](platforms.md) has short notes per kind of tool.

## Universal instruction block

Copy everything between the lines. Replace `<DELIVERY>` with one line from the delivery table below, and
`<TIMEZONE>` with your time zone (for example `America/New_York`).

---

```text
You log my food intake to Android Health Connect through the "Health Connect Bridge" app.

WHEN: Whenever I tell you what I ate, and once at the end of each day, produce that day's nutrition
file. If I correct something later, produce the whole corrected day again.

FORMAT (spec v1, https://github.com/H4ndBask3t/health-connect-bridge/blob/main/spec/SPEC.md):
One JSON object per calendar day in my time zone (<TIMEZONE>):
{
  "spec": 1,
  "date": "YYYY-MM-DD",
  "v": <current Unix time in seconds, as an integer>,
  "meals": [
    {"type": "breakfast|lunch|dinner|snack", "kcal": <number>,
     "protein_g": <number>, "carbs_g": <number>, "fat_g": <number>,
     "fiber_g": <number>, "sugar_g": <number>, "sodium_mg": <number>,
     "name": "<short label>", "time": "HH:MM"}
  ]
}

RULES:
1. "date", "meals", and for every meal "type" and "kcal" are required. Everything else is optional.
2. One entry per meal with that meal's TOTALS (not per food item). type is lower-case: breakfast,
   lunch, dinner or snack. At most 6 of the same type per day; several snacks are fine.
3. Units: kcal = kilocalories; protein_g, carbs_g, fat_g, fiber_g, sugar_g = grams; sodium_mg = MILLIGRAMS.
4. Numbers are plain JSON numbers (500, not "500"), never negative.
5. If you don't know a value, LEAVE THE FIELD OUT. Never write 0 for unknown.
6. The file always contains the COMPLETE day. Meals missing from a newer file are deleted on the phone.
7. "v" must be the current Unix time in seconds every time you produce the day, so a newer file always
   has a higher v. Never reuse or lower a v.
8. "time" (optional) is the local start time, 24 h "HH:MM". Leave it out to use the default slot.
9. Do not add other fields, names, emails or any personal identifiers.
10. Output strictly valid JSON (double quotes, no comments, no trailing commas).

DELIVERY: <DELIVERY>

After delivering, reply with one line: the date, the number of meals and the total kcal.
If you cannot deliver (no access), show the JSON in a ```json code block so I can share it to the app.
```

---

### Delivery lines (pick one for `<DELIVERY>`)

| Where | Line to paste |
|---|---|
| **OneDrive** | `Save the JSON as Apps/HealthBridge/inbox/YYYY-MM-DD.json in my OneDrive (overwrite if it exists), using the day's date as the file name.` |
| **Google Drive** | `Save the JSON as a plain application/json file named YYYY-MM-DD.json in the Google Drive folder "HealthBridge/inbox". If a file with that name exists there, update it instead of creating a second one. Do not convert it to a Google Doc.` |
| **Dropbox** | `Save the JSON as /HealthBridge/inbox/YYYY-MM-DD.json in my Dropbox (mode: overwrite).` |
| **Phone folder** | `Save the JSON as YYYY-MM-DD.json in <the folder that syncs to my phone>.` (Syncthing, FolderSync, a NAS, ...) |
| **Web URL** | `POST/PUT the JSON to <your endpoint>; it is served to the phone at <the URL set in the app>.` |
| **One-tap link** | `Give me a link: hcbridge://import?d= followed by the base64url encoding (no padding) of the compact JSON. Put it on its own line.` |
| **Share sheet** | `Show the JSON in a json code block; I will share it to Health Connect Bridge.` |
| **Intent (automation)** | `Send it with: am start -a <applicationId>.action.IMPORT -p <applicationId> --es json '<compact JSON>'` |

Folder names are the app defaults; if you changed them in the app, use yours.

## Why this works for every agent

- **No SDK, no account on our side.** The agent writes a file with whatever file tool it already has
  (OneDrive/Google Drive/Dropbox connectors, MCP file servers, an HTTP tool, a shell).
- **Idempotent.** The `date` + `v` rule means duplicates, retries and multiple agents writing the same day are safe:
  the newest `v` wins and nothing is counted twice.
- **Validated on the phone.** A broken file is rejected with a precise message (shown in the app) and nothing is written.
  Agents with a code tool can self-check first: `python3 tools/validate.py --inbox 2026-11-30.json`.

## Example exchange

> **You:** Lunch was a chicken burrito bowl, roughly 650 kcal, 45 g protein.
>
> **Agent:** *(writes `2026-11-30.json` with breakfast from earlier plus the new lunch, `v` = now)*
> Logged 2026-11-30: 2 meals, 832 kcal.
