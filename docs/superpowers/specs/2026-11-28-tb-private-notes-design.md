# Turn-based private notes — design

Date: 2026-11-28
Source: forum suggestion by 2yax2022, https://www.pente.org/gameServer/forums/thread.jspa?forumID=5&threadID=233711

## Intent

Turn-based (TB) games can wait days between moves. A player planned a strategy, forgot it during a
6-day wait, and played a bad move. They asked for notes on a game that the opponent cannot see and
that are kept for the game's lifetime.

## Goals

- One private free-text notepad per (game, player) for TB games the player is seated in.
- Available on web, iOS and Android in the first release.
- Subscriber-only to write. Non-subscribers see a locked Notes button that opens the existing
  subscribe prompt.
- Lapsed subscribers can still **read** their existing notes but cannot edit them (owner decision O1).

## Non-goals

- Per-move notes, notes on live games, notes on games you only watch.
- Sharing notes, exporting notes, notes in PGN / game downloads.
- Offline editing or device-local storage.

## Anti-goals (failure even if it "works")

- Any path that delivers a note to anyone except its author: opponent, spectators, the parent of a
  kid account, emails, game-response payloads, PGN, admin pages built for players.
- Breaking older app versions that do not know about notes.
- Losing a player's note text (on lapse, on game end, on a failed save).

## Constraints

- Backend: Java servlets on Tomcat, MariaDB. TB servlets live in `org.pente.turnBased.web`, are
  registered in **both** `dsg_src/httpdocs/WEB-INF/web.xml` and `dsg_src/conf/web.xml`.
- Logged-in user name arrives as request attribute `name` (see `ResignServlet`). Subscriber test is
  `DSGPlayerData.hasPlayerDonated()`.
- Clients: web TB page `gameServer/tb/mobileGame.jsp` (`MoveServlet` forwards to it; it has no
  subscribe prompt today, subscriber-only actions are simply hidden); iOS `BoardViewController.m`
  (gate flag `player.subscriber`, existing "subscribers only" alert near line 3300); Android
  `BoardActivity.java` (gate flag `PentePlayer.mSubscriber`; the reusable subscribers-only dialog is
  in `Game.java` near line 928, strings `undo_subscribers_only` / `subscribe_now`).
- Prod deploy order: SQL migration (main + replica) → server → apps. Apps hide the Notes button when
  the endpoint reply is anything other than valid JSON (404 before deploy, or the 200 HTML login
  page `LoginFilter` serves on an expired session) instead of erroring.

## Approaches

- **A1 New table + dedicated endpoint (chosen).** `tb_note` table, `gameServer/tb/note` servlet with
  GET (read own note) and POST (save). Existing game response untouched → old apps unaffected and the
  payload also served to opponents/spectators never carries notes.
- A2 Embed note in the existing game response. Saves one request, but every render must filter by
  viewer (one bug leaks the note) and strict parsers in old apps may break. Rejected.
- A3 Device-local storage. No sync across devices, gate unenforceable. Rejected.
- Also rejected: storing notes in `tb_message` with a private flag — every existing message read path
  (web, apps, kids copy, transcript email) would need a filter; one miss leaks the note.

Owner picked A1.

## Design

### Data

New migration `dsg_src/sql/2026-11-28-tb-note.sql` (and add to `schema.sql`):

```
tb_note(
  gid      bigint unsigned not null,
  pid      bigint unsigned not null,
  note     text  (utf8mb4),
  updated  datetime not null,
  primary key (gid, pid)
)
```

Upsert on save (`insert ... on duplicate key update`). Empty text deletes the row. No cache layer.

### Endpoint `gameServer/tb/note`

- Requires login. `gid` parameter required.
- Caller must be player 1 or player 2 of that TB game, else 403. This is the only authorization path;
  no admin or parent read access.
- **GET** → JSON `{ "note": "<text or empty>", "canEdit": <bool>, "updated": "<iso or null>" }`.
  Allowed for any seated player regardless of subscription (lapsed readers, O1). `canEdit` =
  `hasPlayerDonated()`.
- **POST** `gid`, `note`, `updated` (the value the client last loaded, empty for a new note) →
  requires `hasPlayerDonated()`, else 403 with a JSON error. Rejects text over 2,000 characters (400).
  If `updated` does not match the stored row, returns 409 with the current note JSON and does not
  write; the client shows "This note was changed on another device", displays the current text, and
  keeps the user's unsaved text in the editor so nothing is lost. On success returns the same JSON as
  GET. **Controller's call** (stale-write protection, from the anti-goal on losing text).
- Allowed in any game state (active, finished, cancelled) as long as the caller is seated.
- Responses `Cache-Control: no-store`.
- Text stored raw; every client renders it as plain text (escape on web).

### Web (`mobileGame.jsp`)

- Notes button near the message box, shown only to seated players.
- Subscriber: opens a textarea panel loaded via GET, Save button POSTs, shows "Saved" / error.
- Lapsed with an existing note: panel opens read-only with a "Renew to edit" link to subscriptions.
- Non-subscriber without a note: button links to `/gameServer/subscriptions` with a one-line
  "Private notes are for subscribers" message (web has no prompt to reuse). **Controller's call.**

### iOS and Android

Same three states as web, using the same endpoint, in the TB board screen only. Subscriber gate in
the UI uses the existing app flags. The server is the authority — the UI gate is only for display.
If GET returns 404, hide the button.

### Kids accounts

Notes are not copied to parents (they are not communication with another person) and are not
included in the kids transcript email. **Builder's/controller's call, flagged for owner review.**

### Account deletion

`DeletePlayerServlet` also deletes the player's `tb_note` rows, with a test. **Controller's call**
(privacy reading of the anti-goals).

## Left to the builder

- Exact button placement and styling per platform (follow each app's TB board conventions; iOS must
  work on iPhone and iPad).
- Servlet class name, storer interface shape, JSON library already used in the backend.
- Test layout, following existing `turnBased/web/test` patterns.
