# TB private notes — wire contract (shared by server, web, iOS, Android plans)

Companion to `2026-11-28-tb-private-notes-design.md`. All three plans implement exactly this.

Endpoint: `/gameServer/tb/note` (same host/auth as other `gameServer/tb/*` calls; login cookie/session).
Responses are `application/json; charset=UTF-8`, `Cache-Control: no-store`.

## Note JSON

```
{ "note": "<string, empty if none>", "canEdit": true|false, "updated": <number epoch ms> | null }
```

- `canEdit` = caller `hasPlayerDonated()`.
- `updated` = null when no note is stored.

## GET `?gid=<long>`

| Case | Status | Body |
|---|---|---|
| seated player (p1 or p2), any subscription, any game state | 200 | Note JSON |
| missing/invalid gid | 400 | `{"error":"bad_request"}` |
| game not found | 404 | `{"error":"not_found"}` |
| caller not p1/p2 | 403 | `{"error":"not_player"}` |

## POST form params `gid`, `note`, `updated` (empty string = client loaded no note)

Checks in this order: gid → game exists → seated → subscriber → length → stale.

| Case | Status | Body |
|---|---|---|
| not subscriber | 403 | `{"error":"subscribers_only"}` |
| `note` longer than 2000 Java chars | 400 | `{"error":"too_long"}` |
| `updated` ≠ stored value (incl. client sent empty but a row exists, or sent a value but row is gone) | 409 | `{"error":"conflict", "note":..., "canEdit":..., "updated":...}` (current server state, nothing written) |
| success | 200 | Note JSON after write |

- Empty `note` deletes the row → 200 with `note:""`, `updated:null`.
- New `updated` = `max(now_ms, previous_updated + 1)` so it always changes.
- 400/403/404 as in GET for gid / existence / seat.
- Missing `note` param → 400 `{"error":"bad_request"}`.

## Client rules (all platforms)

- Any reply that is not parseable JSON with the fields above (404 HTML before deploy, 200 login page on expired session) → hide Notes / show generic error; never crash.
- Notes are available only when the viewer is p1 or p2 of the TB game.
- Web: an always-visible notes box; autosave on blur and before a move is submitted; no Save button. A failed save blocks the move once (the next Submit sends it without saving); a 409 does not bypass, the next Submit retries the save with the user's text. Save requests time out after about 5 s.
- Web finished-game viewer (`viewLiveGameMobile.jsp`): read-only display of the viewer's own note, only when p1/p2 and GET is 200 with a non-empty note; every other reply (403, 404, non-JSON, network error, empty note) leaves it hidden. Never saves.
- Mobile apps: the notes icon is always the normal icon (no lock) and is tinted orange when a note exists. The non-subscriber prompt explains what notes are for.
- Subscriber → editable panel + Save. Not subscriber + stored note → read-only + "Renew to edit". Not subscriber + no note → subscribers-only prompt.
- 409 → show "This note was changed on another device", show the server text, keep the user's unsaved text available (not discarded), and adopt the server `updated` so the next save can succeed.
- Render note as plain text; client-side limit 2000 characters.
