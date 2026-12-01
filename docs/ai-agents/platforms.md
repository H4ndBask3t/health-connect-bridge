# Notes per kind of AI tool

The [universal instruction block](README.md) is the same everywhere; only *how the file gets delivered* differs.

## Chat assistants (consumer chat apps with custom instructions)

- Paste the block into the assistant's custom instructions, "memory", project instructions or a custom assistant/GPT.
- **If the assistant has a cloud-drive connector** (OneDrive, Google Drive, Dropbox), use that delivery line. Make
  sure the connector has write access to the inbox folder.
- **If it has no file access**, use the *one-tap link* or *share sheet* line: the assistant prints a link or a JSON
  block; you tap the link or share the message to Health Connect Bridge. Nothing else to set up.
- Assistants with a code interpreter can run the base64url encoding for the link exactly (recommended over
  "mental" encoding) and can run `tools/validate.py`.
- Voice assistants: ask for the link to be sent to you as a message.

## Agent frameworks, MCP clients and custom agents

- Give the agent a **file-write tool** pointed at the inbox (a filesystem MCP server on a synced folder, a cloud-drive
  MCP server, or a plain HTTP tool for the Microsoft Graph / Google Drive / Dropbox APIs) and add the block to the system prompt.
- Typical uploads (the agent's own credentials, never the phone's):
  - OneDrive: `PUT https://graph.microsoft.com/v1.0/me/drive/root:/Apps/HealthBridge/inbox/2026-11-30.json:/content`
  - Dropbox: `POST https://content.dropboxapi.com/2/files/upload` with `Dropbox-API-Arg: {"path":"/HealthBridge/inbox/2026-11-30.json","mode":"overwrite"}`
  - Google Drive: search `name='2026-11-30.json' and '<folderId>' in parents and trashed=false`; `PATCH .../upload/drive/v3/files/<id>?uploadType=media` if found, otherwise a multipart create with `mimeType: application/json`.
- **Validate before upload**: import `validateText` from `tools/validate.mjs` or call `tools/validate.py`; JSON Schema-aware
  frameworks can use `spec/schema/v1/health-connect-bridge.schema.json` directly as the tool's input schema.
- Exposing it as a tool: a minimal "log_nutrition_day" tool takes the day object (schema above), fills in `v` with the
  current time, validates, and writes `YYYY-MM-DD.json`. Agents then only need to call the tool.
- Multiple agents may write the same day: the highest `v` wins.

## Automation tools and scripts (phone or desktop)

- **On the phone** (Tasker, Automate, MacroDroid, a terminal app): send the IMPORT intent, see [`../intent-api.md`](../intent-api.md).
  The first import asks for confirmation unless you choose "Always allow" in the app.
- **Desktop / server** (cron, a home server, workflow platforms): write the file to a synced folder or cloud inbox, or
  serve it over HTTPS and use the *Web URL* source (`https://host/path/{date}.json`, optional bearer token).
- Webhook-style platforms that receive the AI's output can forward the JSON to the cloud inbox with their own drive connector.

## Things every integration should get right

1. File name = the day's date, `YYYY-MM-DD.json`, in the user's local time zone.
2. Always the whole day; always a fresh `v` (current Unix seconds).
3. Unknown nutrients omitted, not zero; sodium in milligrams.
4. Only health data in the file; no names, emails or account identifiers.
