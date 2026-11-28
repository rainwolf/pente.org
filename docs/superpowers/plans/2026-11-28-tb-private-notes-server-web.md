# TB Private Notes (server + website) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A seated player of a turn-based (TB) game can keep one private note per game: subscribers read and write it, lapsed subscribers read it, nobody else ever sees it. Served at `/gameServer/tb/note` and used by the website's `mobileGame.jsp`.

**Architecture:** A new `tb_note` table behind a small `TBNoteStorer` (interface, MySQL implementation, in-memory test implementation) wired through `Resources`. A new `NoteServlet` keeps all rules in two public static methods (`handleGet`, `handlePost`) that take the logged-in player and the two storers and return a status plus a JSON map, so the tests need no HTTP fakes. `doGet`/`doPost` only parse the request and write JSON. Stale-write protection is a compare-and-set on the `updated` column. The website gets a self-contained `gameServer/js/tbNotes.js` (pure helpers plus DOM glue, tested under `node:vm`) and a Notes button plus panel in `mobileGame.jsp`. `DeletePlayerServlet` deletes the player's notes before deactivating the account.

**Tech Stack:** Java 21 Tomcat webapp, Ant (`build.xml`), JUnit 3.7 `TestCase` run by `junit.textui.TestRunner`, Gson (`dsg_src/lib/gson-2.10.1.jar`), log4j 1.2 `Category`, MariaDB (MyISAM), JSP, plain browser JS tested with Node (`node:vm`). E2E uses Python 3 `urllib` against the local docker stack.

**Spec:** `/Users/waliedothman/mariposa/coding/pente.org-project/pente.org/docs/superpowers/specs/2026-11-28-tb-private-notes-design.md` and the fixed wire contract `/Users/waliedothman/mariposa/coding/pente.org-project/pente.org/docs/superpowers/specs/2026-11-28-tb-private-notes-contract.md`. Read both. The contract wins where they differ (it fixes `updated` as epoch milliseconds, the spec's Data section says `datetime`).

**Base:** branch `tb-private-notes` at `999e092` (spec commit on top of `main` `b19c3c3`). Every `file:line` refers to that commit. Earlier tasks shift lines in the same file, so match on the quoted code, not the number. Paths are relative to `/Users/waliedothman/mariposa/coding/pente.org-project/pente.org/`. `J/` means `dsg_src/java/org/pente/`, `H/` means `dsg_src/httpdocs/gameServer/`.

## Global Constraints

- Repo `pente.org` only, branch `tb-private-notes`. Always `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org`. Commit with `-S`. No co-author or generated-by lines. Never stage `CLAUDE.md` or files this plan did not create or modify.
- Toolchain: `JAVA_HOME=/opt/homebrew/opt/openjdk@21/`, `ant` at `/opt/homebrew/bin/ant`, `node` at `/opt/homebrew/bin/node`. JUnit 3.7: **no `assertFalse`** (use `assertTrue(!x)`). Tests extend `junit.framework.TestCase` and have a `(String name)` constructor.
- Never fetch-and-run packages (`npx`, `uvx`, `pipx run`, `bunx`). Use only installed tools.
- `TEST_ONE <FQCN>` means exactly:
  `rsync -urtd --exclude-from /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/exclude_compile.txt /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/dsg_src/java/ /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/deploy/ && env TMPDIR=/private/tmp/claude-501/tb-notes JAVA_HOME=/opt/homebrew/opt/openjdk@21/ ant -f /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/build.xml test-one -Dtest=<FQCN>`
  Pass prints `OK (N tests)` then `BUILD SUCCESSFUL`. Failure prints `FAILURES!!!` or a `javac` error then `BUILD FAILED`. Route output through `ctx_execute` and grep `OK (|FAILURES|error:|BUILD`.
- `TEST_ALL` means the same rsync, then `ant -f .../build.xml test` with the same env. Each new test class gets one `<java classname="junit.textui.TestRunner" fork="true" failonerror="true">` block in the `test` target, after the `TombstoneTurnRowsTest` block (`build.xml:309-312`).
- Tests never live under a `client/` path (`build.xml:37` excludes `**/client/**`).
- Scratch, temp and E2E files live only under `/private/tmp/claude-501/tb-notes/` (create it). `deploy/` and `deployClasses/` are the gitignored build dirs. Before each commit, `git -C <repo> status --porcelain | grep '^??'` lists nothing this plan did not mean to add.
- Local stack is an isolated dev backend. `./justCompile` from the repo root compiles and restarts the `pente.org` container (no hot reload). Only `H/`, `dsg_src/httpdocs/join.jsp` and `WEB-INF/classes/org` are mounted live (`docker-compose.yml:42-44`), so JSP and JS edits under `H/` are instant. `WEB-INF/web.xml` is **not** mounted (the image bakes it in via `Dockerfile:18`): after editing it, run `WEBXML_CP` = `docker compose -f /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/docker-compose.yml cp /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/dsg_src/httpdocs/WEB-INF/web.xml pente.org:/usr/local/tomcat/webapps/ROOT/WEB-INF/web.xml` before `./justCompile`, or the container keeps its old mappings and `/gameServer/tb/note` is a 404.
- Local SQL: `docker compose -f /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/docker-compose.yml exec -T main_db sh -c 'mariadb -uroot -p"$MYSQL_ROOT_PASSWORD" dsg'` with SQL on stdin. Local Redis: `docker compose -f .../docker-compose.yml exec -T pente_cache redis-cli <cmd>`. Never print `.env` values.
- Wire contract values, verbatim: endpoint `/gameServer/tb/note`. Note JSON `{"note": <string, "" if none>, "canEdit": <bool>, "updated": <epoch ms number> | null}`. Errors `{"error":"bad_request"}` 400, `{"error":"not_found"}` 404, `{"error":"not_player"}` 403, `{"error":"subscribers_only"}` 403, `{"error":"too_long"}` 400, `{"error":"conflict","note":…,"canEdit":…,"updated":…}` 409. Responses `application/json; charset=UTF-8` and `Cache-Control: no-store`.
- POST check order (contract): gid → game exists → seated → subscriber → length → stale.
- Length limit: `note.length() > 2000` (Java chars) is `too_long`. New `updated` = `max(now_ms, previous_updated + 1)`. Empty `note` deletes the row and returns `note:""`, `updated:null`.
- `canEdit` = `DSGPlayerData.hasPlayerDonated()`. GET is allowed for any seated player in any game state.
- The only read path for a note is `NoteServlet` with the caller seated in the game. No admin, parent, kid-copy, email, PGN or game-payload path reads `tb_note`.
- Website copy (exact): button `Notes`; button `Save`; status `Saved`; conflict `This note was changed on another device`; locked `Private notes are for subscribers.` with link `Subscribe`; read-only `Your subscription has ended. You can read this note but not edit it.` with link `Renew to edit`; load error `Couldn't load notes. Please try again.`; save error `Couldn't save the note. Please try again.`; too long `Notes can be at most 2000 characters.` Both links go to `/gameServer/subscriptions` (mapped at `dsg_src/httpdocs/WEB-INF/web.xml:714`).
- The website renders note text only through `.value` and `.textContent`, never `innerHTML`.

## Review Focus

1. **Two devices save at once.** Both loaded the same `updated`; the second save must get 409 with the first one's text, never silently overwrite it. The race window between load and write is closed by the storer's compare-and-set. Pinned by `testRaceBetweenLoadAndWriteIs409` (Task 3).
2. **Text that looks like HTML, and emoji.** `<script>alert(1)</script>` and `😀` must come back byte-identical from the server and show as literal text on the page. Pinned by `testRawTextRoundTrip` (Task 3), the no-`innerHTML` glue test (Task 5) and E2E scenario 3 (MariaDB `utf8mb4` round trip, Task 6).
3. **Exactly at the limit.** 2000 chars saves, 2001 is `too_long`, and 1000 emoji (2000 UTF-16 chars) saves. The browser's `maxlength` counts the same UTF-16 units. Pinned by `testLengthLimit` (Task 3).
4. **Subscription lapses.** The stored note stays readable (GET 200, `canEdit:false`). A POST is 403 and leaves the note untouched, including an empty-note POST, which must not delete it. Pinned by `testLapsedReadsButCannotWrite` (Task 3) and E2E scenario 5.
5. **Expired session or pre-deploy 404.** The web panel gets an HTML page (200 login page or 404). It must show the load error and not throw. Pinned by `parse-html` and `glue-html` in `tbNotes.test.js` (Task 5).

Not a test gap but stated for the reviewer: notes cannot reach kids copy, transcript emails, PGN or game payloads. They live in a new table that only `MySQLTBNoteStorer` touches. `KidCopyMailer`, `CacheTBStorer`, `tbpgn.jsp`, `mobile/json/game.jsp` and `mobileGame.jsp`'s server-side code never call `TBNoteStorer`. Task 6 Step 1 proves this with a grep.

---

### Task 0: Branch

- [ ] **Step 1:** `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org rev-parse --verify tb-private-notes`. If it fails: `git -C … checkout main && git -C … pull --ff-only && git -C … checkout -b tb-private-notes`. If it exists: `git -C … checkout tb-private-notes`. Expected: `git -C … branch --show-current` prints `tb-private-notes`.

---

### Task 1: `tb_note` table

**Files:**
- Create: `dsg_src/sql/2026-11-28-tb-note.sql`
- Modify: `dsg_src/sql/schema.sql` (insert before `DROP TABLE IF EXISTS \`tb_set\`;` at line 1060, so tables stay alphabetical)

**Interfaces:**
- Produces: table `tb_note(gid bigint(20) unsigned, pid bigint(20) unsigned, note text, updated bigint(20))`, primary key `(gid, pid)`, key `pid (pid)`.

- [ ] **Step 1: Write the migration.** Header in the style of `dsg_src/sql/2026-10-19-kid-accounts.sql`:

```sql
-- TB private notes: one private note per (turn-based game, seated player).
-- Apply to live + replica DBs before deploying the classes. Idempotent.
-- updated = epoch milliseconds of the last save (wire contract field "updated").

CREATE TABLE IF NOT EXISTS tb_note (
  gid bigint(20) unsigned NOT NULL,
  pid bigint(20) unsigned NOT NULL,
  note text NOT NULL,
  updated bigint(20) NOT NULL,
  PRIMARY KEY (gid, pid),
  KEY pid (pid)
) ENGINE=MyISAM DEFAULT CHARSET=utf8mb4;
```

`KEY pid` serves `DeletePlayerServlet`'s `delete … where pid = ?`. `text` holds 65,535 bytes, enough for 2000 chars at 4 bytes each.

- [ ] **Step 2: Add to `schema.sql`** in the dump's own format (`DROP TABLE IF EXISTS`, the two `/*!40101 … */` lines, backticked `CREATE TABLE` with the same columns and keys, closing `/*!40101 SET character_set_client = @saved_cs_client */;`), copying the shape of the `tb_move` block above it.

- [ ] **Step 3: Apply locally twice.** Pipe the migration file into the Local SQL command two times, then `show create table tb_note;`. Expected: both runs exit 0 (idempotent), output shows `PRIMARY KEY (\`gid\`,\`pid\`)`, `KEY \`pid\``, `DEFAULT CHARSET=utf8mb4`.

- [ ] **Step 4: Commit.** `git -C … add dsg_src/sql/2026-11-28-tb-note.sql dsg_src/sql/schema.sql && git -C … commit -S -m "TB notes: tb_note table"`

---

### Task 2: Note storer and wiring

**Files:**
- Create: `J/turnBased/TBNote.java`, `J/turnBased/TBNoteStorer.java`, `J/turnBased/MySQLTBNoteStorer.java`
- Create: `J/turnBased/test/InMemoryTBNoteStorer.java`
- Modify: `J/gameServer/server/Resources.java` (field beside `tbGameStorer`, line 53; getter/setter after `setTbGameStorer`, lines 330-332)
- Modify: `J/gameServer/server/DSGContextListener.java` (after `resources.setTbGameStorer(tbGameStorer);`, line 331; import beside line 58)

**Interfaces:**
- Produces:
  - `public final class TBNote implements java.io.Serializable` with `public TBNote(long gid, long pid, String note, long updated)` and getters `getGid()`, `getPid()`, `getNote()`, `getUpdated()` (all final fields).
  - `public interface TBNoteStorer`, every method `throws TBStoreException`:
    - `TBNote load(long gid, long pid)`: null when no row.
    - `boolean insert(TBNote note)`: false when a row for `(gid, pid)` already exists, nothing written.
    - `boolean update(TBNote note, long expectedUpdated)`: writes note text and `updated` only if the stored row has `updated == expectedUpdated`; false otherwise (including no row).
    - `boolean delete(long gid, long pid, long expectedUpdated)`: same compare rule; false when nothing matched.
    - `void deleteAllForPlayer(long pid)`
  - `public class MySQLTBNoteStorer implements TBNoteStorer`, `public MySQLTBNoteStorer(DBHandler dbHandler)`.
  - `public class InMemoryTBNoteStorer implements TBNoteStorer` (package `org.pente.turnBased.test`), same semantics over a `HashMap<String, TBNote>` keyed `gid + ":" + pid`, all methods `synchronized`, plus `public synchronized int size()` for tests. Methods are non-final so tests can subclass it to inject a concurrent write.
  - `Resources.getTbNoteStorer()` / `Resources.setTbNoteStorer(TBNoteStorer)`.

- [ ] **Step 1: Write `TBNote` and `TBNoteStorer`** with the Javadoc above on each method.

- [ ] **Step 2: Write `MySQLTBNoteStorer`.** Connection handling exactly like `MySQLKidStorer` (`J/gameServer/kids/MySQLKidStorer.java:26-46`: `dbHandler.getConnection()`, close statement, `dbHandler.freeConnection(con)` in `finally`), wrapping `SQLException` in `new TBStoreException("Problem <what>", e)`. Always the main `dbHandler`, never the replica: a stale read would turn into a false 409. SQL:
  - load: `select note, updated from tb_note where gid = ? and pid = ?`
  - insert: `insert into tb_note (gid, pid, note, updated) values (?, ?, ?, ?)`. Catch `SQLException` with `e.getErrorCode() == 1062` (duplicate key) and return false. Rethrow anything else.
  - update: `update tb_note set note = ?, updated = ? where gid = ? and pid = ? and updated = ?`, return `executeUpdate() == 1`. MariaDB reports changed rows; that is safe here because the new `updated` always differs from the old one.
  - delete: `delete from tb_note where gid = ? and pid = ? and updated = ?`, return `executeUpdate() == 1`.
  - deleteAllForPlayer: `delete from tb_note where pid = ?`.

- [ ] **Step 3: Write `InMemoryTBNoteStorer`** with the same semantics.

- [ ] **Step 4: Wire it.** `Resources`: `private TBNoteStorer tbNoteStorer;` plus getter/setter. `DSGContextListener`, right after `resources.setTbGameStorer(tbGameStorer);`: `resources.setTbNoteStorer(new MySQLTBNoteStorer(dbHandler));` and `log4j.info("contextInitialized(), created TBNoteStorer");`. No cache layer (spec).

- [ ] **Step 5: Compile.** Run `TEST_ALL`. Expected: `BUILD SUCCESSFUL`, existing tests still `OK`.

- [ ] **Step 6: Check the compare-and-set SQL on the local DB.** Pipe into the Local SQL command, using `gid=999999999, pid=999999999` (no real game has them):
  `insert into tb_note values (999999999,999999999,'a',5); select row_count();` → 1.
  `update tb_note set note='b', updated=6 where gid=999999999 and pid=999999999 and updated=5; select row_count();` → 1.
  The same update again (`updated=5` no longer matches) → 0.
  `insert into tb_note values (999999999,999999999,'c',7);` → `ERROR 1062`.
  `delete from tb_note where gid=999999999 and pid=999999999 and updated=6; select row_count();` → 1.
  Expected: exactly those values, and the table is empty for that key afterwards.

- [ ] **Step 7: Commit.** `git -C … commit -S -m "TB notes: note storer and wiring"` (stage the six Java files only: `TBNote.java`, `TBNoteStorer.java`, `MySQLTBNoteStorer.java`, `test/InMemoryTBNoteStorer.java`, `Resources.java`, `DSGContextListener.java`).

---

### Task 3: `NoteServlet` at `/gameServer/tb/note`

**Files:**
- Create: `J/turnBased/web/NoteServlet.java`
- Test: `J/turnBased/web/test/NoteServletTest.java`
- Modify: `dsg_src/httpdocs/WEB-INF/web.xml`: `<servlet>` after `ResignServlet`'s (lines 358-361), `<servlet-mapping>` after `/gameServer/tb/resign`'s (lines 788-791)
- Modify: `dsg_src/conf/web.xml`: same two blocks after `ResignServlet`'s (lines 195-198 and 496-499), two-space indent as in that file
- Modify: `build.xml` (add `org.pente.turnBased.web.test.NoteServletTest` to the `test` target)

**Interfaces:**
- Consumes: Task 2's `TBNote`, `TBNoteStorer`, `InMemoryTBNoteStorer`, `Resources.getTbNoteStorer()`; existing `TBGameStorer.loadGame(long)`, `TBGame.getPlayer1Pid()/getPlayer2Pid()`, `DSGPlayerData.getPlayerID()/hasPlayerDonated()/isGuest()`, test helpers `org.pente.turnBased.test.InMemoryTBGameStorer`, `org.pente.gameServer.core.SimpleDSGPlayerData` (`setPlayerID`, `setName`, `setSubscriberLevel`).
- Produces (all `public static` in `NoteServlet`, so tests in `org.pente.turnBased.web.test` can call them):
  - `public static final class Reply { public final int status; public final Map<String, Object> body; }` (`LinkedHashMap`, keys in contract order).
  - `static long parseGid(String s)`: positive long, else `-1` (null, blank, non-numeric, `<= 0`, overflow). Trims.
  - `static Reply handleGet(String gidParam, DSGPlayerData me, TBGameStorer games, TBNoteStorer notes) throws TBStoreException`
  - `static Reply handlePost(String gidParam, String noteParam, String updatedParam, DSGPlayerData me, TBGameStorer games, TBNoteStorer notes, long nowMs) throws TBStoreException`
  - `static String toJson(Map<String, Object> body)`: `new GsonBuilder().serializeNulls().create()`.
  - Servlet registered as `NoteServlet`, URL `/gameServer/tb/note`. `LoginFilter` already requires login for it: it is mapped to `/*` (`web.xml:246-249`) and `SimpleLoginAccessController.requiresLogin` matches any URI containing `/tb/` (`SimpleLoginAccessController.java:52-54`). No change there.

Rules (both handlers): `parseGid == -1` → 400 `bad_request`. `games.loadGame(gid) == null` → 404 `not_found`. `me == null`, `me.isGuest()`, or `me.getPlayerID()` not equal to `getPlayer1Pid()`/`getPlayer2Pid()` → 403 `not_player`. GET then → 200 Note JSON. POST continues: `!me.hasPlayerDonated()` → 403 `subscribers_only`. `noteParam == null` → 400 `bad_request` (a missing field must never delete a note). `noteParam.length() > 2000` → 400 `too_long`. Stale check: `updatedParam` null or blank means "no note loaded"; a number means that value; anything else never matches. Compare with the stored row (`load`). Mismatch → 409 `{"error":"conflict", note, canEdit, updated}` of the current row. Then write: empty note with no row → 200 empty; empty note with a row → `delete(gid, pid, cur.updated)`; text with no row → `insert` with `updated = nowMs`; text with a row → `update` with `updated = max(nowMs, cur.updated + 1)`. A write returning false → reload and answer 409 as above. Success → 200 Note JSON of the new state (`updated:null` after a delete). Empty Note JSON is `note:""`, `updated:null`.

- [ ] **Step 1: Write the failing tests** in `NoteServletTest` (header comment `Run: ant test-one -Dtest=org.pente.turnBased.web.test.NoteServletTest`). Fixture: `InMemoryTBGameStorer` holding one TB_PENTE game created like `CacheTBStorerKidTest.createGame` (`J/turnBased/test/CacheTBStorerKidTest.java:65-80`) with `P1 = 11`, `P2 = 22`, plus `InMemoryTBNoteStorer`. Players via `SimpleDSGPlayerData` with `setPlayerID`; subscriber = `setSubscriberLevel(1)`, non-subscriber = level 0; `STRANGER = 33`. `NOW = 1_000_000L`. Assertions:
  - `testParseGid`: `"42"` → 42, `" 42 "` → 42; `null`, `""`, `"abc"`, `"0"`, `"-5"`, `"99999999999999999999"` → -1.
  - `testGetErrors`: bad gid → 400 and body `{error=bad_request}`; unknown gid → 404 `not_found`; stranger → 403 `not_player`; `me == null` → 403 `not_player`.
  - `testGetEmptyForSeatedNonSubscriber`: P2 (level 0) → 200, `toJson(body)` equals exactly `{"note":"","canEdit":false,"updated":null}`.
  - `testSaveNewNote`: P1 subscriber POST `note="plan: block left"`, `updated=""` → 200, `note` equals the text, `canEdit` true, `updated` equals `Long.valueOf(NOW)`.
  - `testOpponentSeesOnlyOwnNote`: after P1 saves `"p1 secret"`, `handleGet` as P2 (subscriber) returns `note` `""` and `updated` null; P2 saves `"p2 plan"`; P1's GET still returns `"p1 secret"`; `notes.size() == 2`.
  - `testUpdateBumpsUpdated`: save at `NOW`, then save again with `updated=String.valueOf(NOW)` and `nowMs = NOW` (same clock) → 200, `updated == NOW + 1`. Save again with `nowMs = NOW + 500` → `updated == NOW + 500`.
  - `testStaleIs409`: saved at `NOW`; POST with `updated=""` → 409, body `error=conflict`, `note` is the stored text, `updated == NOW`, stored text unchanged. POST with `updated="123"` → 409. POST with `updated="abc"` → 409. Row deleted by another device, then POST with `updated=String.valueOf(NOW)` → 409 with `note ""`, `updated` null.
  - `testEmptyNoteDeletes`: saved at `NOW`; POST `note=""`, `updated=NOW` → 200, `toJson` equals `{"note":"","canEdit":true,"updated":null}`, `notes.size() == 0`. POST `note=""`, `updated=""` with no row → 200, same body.
  - `testLengthLimit`: 2000 × `"a"` → 200; 2001 × `"a"` → 400 `too_long`, nothing stored; 1000 × `"😀"` (`length() == 2000`) → 200.
  - `testMissingNoteParamIsBadRequest`: saved note, POST with `noteParam == null` → 400 `bad_request`, note still stored.
  - `testNonSubscriberPostIs403`: P2 level 0 POST → 403 `subscribers_only`, nothing stored.
  - `testLapsedReadsButCannotWrite`: P1 saves as subscriber; then P1 with level 0: GET → 200 with the text, `canEdit` false; POST `note="new"` → 403 `subscribers_only`; POST `note=""` → 403; stored text unchanged.
  - `testCheckOrder`: stranger non-subscriber with a 3000-char note → 403 `not_player` (seat before subscriber before length); seated non-subscriber with a 3000-char note → 403 `subscribers_only`; seated subscriber with 3000 chars and a stale `updated` → 400 `too_long` (length before stale). Also on POST: bad gid (`"abc"`) → 400 `bad_request`; unknown gid → 404 `not_found` (contract: "400/403/404 as in GET").
  - `testRaceBetweenLoadAndWriteIs409`: an anonymous subclass of `InMemoryTBNoteStorer` whose `update` first calls `super.update(new TBNote(gid, P1, "other device", NOW + 7), expectedUpdated)` and then `super.update(note, expectedUpdated)`. With a note saved at `NOW`, POST `"mine"` with `updated=NOW` → 409, body `note` = `"other device"`, `updated == NOW + 7`.
  - `testRawTextRoundTrip`: save `"<script>alert(1)</script> & 😀\nline2"` → GET returns it unchanged, and `toJson` contains no `&lt;`.
  - `testFinishedGameStillReadable`: set the game's state to `TBGame.STATE_COMPLETED` (store it with `updateGameAfterMove`) → GET 200 and subscriber POST 200.

- [ ] **Step 2: Run.** `TEST_ONE org.pente.turnBased.web.test.NoteServletTest`. Expected: `BUILD FAILED` with `cannot find symbol … NoteServlet`.

- [ ] **Step 3: Implement `NoteServlet`.** `init` gets `Resources` from the context like `ResignServlet.init` (`J/turnBased/web/ResignServlet.java:35-41`). `doGet` and `doPost` load `me` from request attribute `name` via `resources.getDsgPlayerStorer().loadPlayer(name)` (null when `name` is null or blank), call the handler with `System.currentTimeMillis()`, and write the reply. Write like `MessageJsonServlet.write` (`J/message/MessageJsonServlet.java:212-219`): `setStatus`, `Cache-Control: no-store`, `Pragma: no-cache`, content type `application/json`, encoding `UTF-8`. `TBStoreException` or `DSGPlayerStoreException` → log with `log4j.error("NoteServlet: " + gid, e)` and answer 500 `{"error":"server_error"}`. Never log the note text. Body decoding relies on `SetCharacterEncodingFilter` (UTF-8), mapped to `/*` before `LoginFilter` in `dsg_src/httpdocs/WEB-INF/web.xml:17-30`. `LoginFilter` reads params first, so `request.setCharacterEncoding` in the servlet would be too late. Don't add it. E2E scenario 3 checks the emoji round trip.

- [ ] **Step 4: Run.** Same command. Expected: `OK (16 tests)`, `BUILD SUCCESSFUL`.

- [ ] **Step 5: Register the servlet** in both `web.xml` files and add the test to `build.xml`. Run `TEST_ALL`. Expected: `BUILD SUCCESSFUL`. Then `grep -c "gameServer/tb/note<" dsg_src/httpdocs/WEB-INF/web.xml dsg_src/conf/web.xml` prints `1` for each. (Local deploy of the mapping happens in Task 6 via `WEBXML_CP`.)

- [ ] **Step 6: Commit.** `git -C … commit -S -m "TB notes: /gameServer/tb/note endpoint"`

---

### Task 4: Delete notes when an account is deleted

**Files:**
- Modify: `J/gameServer/client/web/DeletePlayerServlet.java` (`init`, lines 27-38; success branch, lines 76-99)
- Test: `J/gameServer/core/test/DeletePlayerTbNotesTest.java` (outside `client/`, the way `IgnoreRulesTest` lives in `core/test` for `client/web/IgnoreRules`)
- Modify: `build.xml` (add `org.pente.gameServer.core.test.DeletePlayerTbNotesTest`)

**Interfaces:**
- Consumes: `TBNoteStorer.deleteAllForPlayer(long)`, `InMemoryTBNoteStorer`, `Resources.getTbNoteStorer()`.
- Produces: `public static boolean deleteTbNotes(TBNoteStorer storer, long pid)` in `DeletePlayerServlet`. It returns false when `storer` is null or throws `TBStoreException` (logged with `log4j.error`), true otherwise.

- [ ] **Step 1: Write the failing test** `DeletePlayerTbNotesTest`:
  - `testDeletesOnlyThatPlayersNotes`: notes `(10, 1)`, `(11, 1)`, `(10, 2)`; `deleteTbNotes(storer, 1)` is true; `load(10,1)` and `load(11,1)` are null; `load(10,2)` is still there.
  - `testNullStorerFails`: `deleteTbNotes(null, 1)` is false.
  - `testStorerErrorFails`: a subclass of `InMemoryTBNoteStorer` whose `deleteAllForPlayer` throws `TBStoreException` → false.

- [ ] **Step 2: Run.** `TEST_ONE org.pente.gameServer.core.test.DeletePlayerTbNotesTest`. Expected: `BUILD FAILED`, `cannot find symbol … deleteTbNotes`.

- [ ] **Step 3: Implement.** `init` also reads `resources = (Resources) ctx.getAttribute(Resources.class.getName())`. In the success branch, before `watchManager.deleteWatches` and `dsgPlayerData.deRegister(DSGPlayerData.DEACTIVE)`: if `!deleteTbNotes(resources == null ? null : resources.getTbNoteStorer(), dsgPlayerData.getPlayerID())`, set `deletePlayerError = "Database error."` and skip the rest of the branch. The account then stays active, so the player can retry and no note outlives a deleted account. Add imports `org.pente.gameServer.server.Resources`, `org.pente.turnBased.TBNoteStorer` and `org.pente.turnBased.TBStoreException` (the file imports only `org.pente.gameServer.core.*`, `org.pente.jive.*`, Jive and servlet/log4j packages, lines 3-14).

- [ ] **Step 4: Run.** Same command, then `TEST_ALL`. Expected: `OK (3 tests)`, then `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit.** `git -C … commit -S -m "TB notes: delete a player's notes on account deletion"`

---

### Task 5: Notes on the website TB page

**Files:**
- Create: `H/js/tbNotes.js`
- Test: `H/js/tbNotes.test.js` (same `fs`/`vm`/`assert` pattern as `H/js/boardCommon.test.js:1-8`)
- Modify: `H/tb/mobileGame.jsp`: markup after the `<% } %>` that closes the message-input block (line 300, just below `#messageBox` at line 293); script include just before the main `<script type="text/javascript">` at line 636.

**Interfaces:**
- Consumes: Task 3's endpoint and the contract JSON.
- Produces (globals in `tbNotes.js`, no module system, browser and `vm` friendly):
  - `tbNoteParse(status, text)` → `{kind:'note', note, canEdit, updated}` when status 200 and the JSON has `note` string, `canEdit` boolean, `updated` number or null; `{kind:'conflict', note, canEdit, updated}` for 409 with `error === 'conflict'` and those fields; otherwise `{kind:'error', error}` where `error` is the JSON's `error` string or null (bad JSON, HTML, missing fields). Never throws.
  - `tbNoteMode(reply)` → `'edit'` if `canEdit`; `'readonly'` if not and `note !== ''`; else `'locked'`.
  - `tbNoteSaveBody(gid, text, updated)` → `'gid=' + gid + '&note=' + encodeURIComponent(text) + '&updated=' + (updated === null ? '' : updated)`.
  - `tbNotesInit(gid)`, `tbNotesToggle()`, `tbNotesSave()`: DOM glue using element ids `tbNotesPanel`, `tbNotesStatus`, `tbNotesText`, `tbNotesServer`, `tbNotesSave`, `tbNotesLink`. Uses `fetch(url, {credentials: 'same-origin', cache: 'no-store'})`; POST sends `tbNoteSaveBody` with header `Content-Type: application/x-www-form-urlencoded`. Keeps the last server `updated` in a module variable.

Glue behaviour: `tbNotesToggle()` shows or hides the panel; each open does a GET to `/gameServer/tb/note?gid=<gid>`. `edit` shows the textarea (editable, `maxlength=2000`) and Save. `readonly` shows the textarea `readOnly`, no Save, the read-only line and the `Renew to edit` link. `locked` hides the textarea and Save, shows the locked line and the `Subscribe` link. A load error shows the load-error line only. `tbNotesSave()`: text over 2000 → the too-long line, no request. 200 → `Saved`, adopt `updated`, hide `tbNotesServer`. 409 → conflict line, put the server note into `tbNotesServer.textContent` and show it, adopt the server `updated`, leave the textarea value unchanged; if the reply has `canEdit:false`, switch to read-only but keep the user's text in the textarea. 403 `subscribers_only` → read-only line, textarea `readOnly`, text kept. Any other reply → save-error line, text kept.

- [ ] **Step 1: Write the failing tests** in `tbNotes.test.js`. Load `tbNotes.js` into a `vm` context whose `document.getElementById` returns fake elements (`{value, textContent, readOnly, style:{display}}`). Each fake defines an `innerHTML` setter that throws `new Error('innerHTML used')`. `fetch` is a stub that records `(url, opts)` and resolves `{status, text: () => Promise.resolve(body)}`. Glue cases `await new Promise(r => setImmediate(r))` (twice) after each call before asserting. Cases (print `OK: tbNotes <n> assertions` at the end):
  - `parse-ok`: `(200, '{"note":"x","canEdit":true,"updated":5}')` → kind `note`, updated 5.
  - `parse-null`: `(200, '{"note":"","canEdit":false,"updated":null}')` → kind `note`, updated null.
  - `parse-html`: `(200, '<html>login</html>')` → kind `error`, error null.
  - `parse-missing-field`: `(200, '{"note":"x"}')` → kind `error`.
  - `parse-conflict`: `(409, '{"error":"conflict","note":"s","canEdit":true,"updated":9}')` → kind `conflict`.
  - `parse-403`: `(403, '{"error":"subscribers_only"}')` → kind `error`, error `subscribers_only`.
  - `mode`: `{canEdit:true,note:''}` → `edit`; `{canEdit:false,note:'x'}` → `readonly`; `{canEdit:false,note:''}` → `locked`.
  - `body`: `tbNoteSaveBody(7, 'a b&c😀', null)` → `'gid=7&note=a%20b%26c%F0%9F%98%80&updated='`; with `updated 12` ends `'&updated=12'`.
  - `glue-load-edit`: GET stub returns a note with `canEdit:true` and text `<b>hi</b>` → `tbNotesText.value === '<b>hi</b>'`, `readOnly` false, the fetch URL is `/gameServer/tb/note?gid=7`, and `opts.credentials === 'same-origin'`.
  - `glue-html`: GET stub returns `200 '<html>'` → status `textContent` is `Couldn't load notes. Please try again.` and nothing threw.
  - `glue-conflict`: after loading `updated 5`, the user types `mine`, the POST stub returns 409 with note `theirs`, `updated 9` → textarea still `mine`, `tbNotesServer.textContent === 'theirs'`, status is `This note was changed on another device`; the next save's body ends `&updated=9`.
  - `glue-too-long`: textarea holds 2001 chars → no fetch call, status `Notes can be at most 2000 characters.`
  - No case sets `innerHTML` (the throwing setter proves it).

- [ ] **Step 2: Run.** `node /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/dsg_src/httpdocs/gameServer/js/tbNotes.test.js`. Expected: fails with `ENOENT … tbNotes.js`.

- [ ] **Step 3: Implement `tbNotes.js`** per the Interfaces and glue behaviour above, with the exact copy from Global Constraints.

- [ ] **Step 4: Run.** Same command. Expected: `OK: tbNotes <n> assertions`, exit 0. Also `grep -n innerHTML dsg_src/httpdocs/gameServer/js/tbNotes.js` prints nothing.

- [ ] **Step 5: Add the markup to `mobileGame.jsp`**, inside `<% if (amIaPlayer) { %> … <% } %>` (`amIaPlayer` is defined at line 156): a `<div style="margin-top:10px;">` holding `<a class="boldbuttons" href="javascript:tbNotesToggle();"><span>Notes</span></a>`, then `<div id="tbNotesPanel" style="display:none; width:550px; margin-top:10px; clear:both;">` with `#tbNotesStatus`, `<textarea id="tbNotesText" maxlength="2000" rows="6" style="width:540px;"></textarea>`, `<div id="tbNotesServer" style="display:none; white-space:pre-wrap; background:#eee;"></div>`, `<a id="tbNotesSave" class="boldbuttons" href="javascript:tbNotesSave();"><span>Save</span></a>`, and `<a id="tbNotesLink" href="/gameServer/subscriptions"></a>`. Before line 636, also inside `if (amIaPlayer)`: `<script src="/gameServer/js/tbNotes.js?v=<%= new java.io.File(String.valueOf(application.getRealPath("/gameServer/js/tbNotes.js"))).lastModified() %>"></script>` (cache-buster copied from `H/boardScripts.jspf:7`) and `<script>tbNotesInit(<%= game.getGid() %>);</script>`. The JSP never prints note text: the note is loaded only by the client after the page renders.

- [ ] **Step 6: Check the rendered page.** Using the Task 6 harness login (or by hand with Python `urllib`), GET `/gameServer/tb/game?gid=<a game iostest is seated in>&command=load&mobile` as `iostest` → the HTML contains `tbNotesToggle` and `tbNotes.js?v=`. As a player not seated in that game → the HTML contains neither. Expected: both checks hold. If a seated game is not ready yet, run this step as part of Task 6.

- [ ] **Step 7: Commit.** `git -C … commit -S -m "TB notes: Notes panel on the website game page"`

---

### Task 6: Local stack E2E

**Files:**
- Create, outside the repo only: `/private/tmp/claude-501/tb-notes/e2e/notes_e2e.py` (Python 3 `urllib`, unverified SSL context `ssl._create_unverified_context()`, the equivalent of `curl -k`; `curl`/`wget` are hook-blocked). Accounts `iostest` (P1) and `graviton` (P2): read the passwords from `/Users/waliedothman/.claudeboat/projects/-Users-waliedothman-mariposa-coding-pente-org-project/memory/local-backend-test-accounts.md`, export them as `TBN_A_PASS` / `TBN_B_PASS`, and send them as `name2`/`password2` params on each request (how the apps log in through `LoginFilter`). Never write them to a file.

**Interfaces:**
- Consumes: Tasks 1-5 deployed locally: first `WEBXML_CP` (copies the new `web.xml` into the container), then `./justCompile`, then wait until `https://localhost/gameServer/index.jsp` answers 200.

- [ ] **Step 0: Preflight.** Authenticated (iostest) GET `/gameServer/tb/note` with no `gid` → status 400, `Content-Type` starting `application/json`, body `{"error":"bad_request"}`. A 404 HTML page means the `web.xml` copy was skipped: run `WEBXML_CP`, then `docker compose -f docker-compose.yml restart pente.org`, retry. Do not start Step 1 until this passes.

- [ ] **Step 1: Leak-path grep.** `grep -rlE 'tb_note|TBNote' dsg_src/java dsg_src/httpdocs --include='*.java' --include='*.jsp' --include='*.jspf' --include='*.js'` (ignore `graphify-out` hits). Expected: only `TBNote.java`, `TBNoteStorer.java`, `MySQLTBNoteStorer.java`, `NoteServlet.java`, `Resources.java`, `DSGContextListener.java`, `DeletePlayerServlet.java` and the test files. No JSP, no `kids/`, no `CacheTBStorer`, no `message/`.

- [ ] **Step 2: Set up state** via Local SQL.
  - Pids: `select pid, name from dsg_player where name in ('iostest','graviton');`.
  - Existing subscriptions: `select pid, level, paymentdate, transactionid from dsg_subscribers where pid in (<a>,<b>);` and the same for `dsg_subscribers_ios`. If either account is an active subscriber through a row this plan did not create, stop and report, because the lapse scenario needs both accounts to be non-subscribers by default.
  - Game: `select gid, state from tb_game where state='A' and ((p1_pid=<a> and p2_pid=<b>) or (p1_pid=<b> and p2_pid=<a>)) limit 1;`. If there is none, iostest invites graviton through `/gameServer/tb/newGame` and graviton accepts through `/gameServer/tb/replyInvitation` (read `NewGameServlet` and `ReplyInvitationServlet` for the required params). Record `<gid>`. Also record `<othergid>`: any `tb_game` row where neither pid is iostest. If none exists, mark scenario 2c as not run.
  - Subscribe iostest: `insert into dsg_subscribers (pid, level, paymentdate, transactionid, amount, verified) values (<a>, 131072, now(), 'tbnote-e2e-a', 0, 1);` (131072 = `MySQLDSGPlayerStorer.ONEYEAR`, `MySQLDSGPlayerStorer.java:54`). Then drop the cached player: `redis-cli HDEL pid:player <a>` (namespace `pid:player`, `RedisConnectionManager.java:85`). If the next GET still shows `canEdit:false`, also run `docker compose -f docker-compose.yml restart pente.org` and retry.

- [ ] **Step 3: Run the scenarios.** For every reply, assert the status, `Content-Type` starting `application/json`, `Cache-Control: no-store`, and the exact JSON. Print `PASS <n>` per scenario and `ALL OK` at the end.
  1. iostest GET `?gid=<gid>` → 200, `canEdit:true`. Remember `updated` (null on a clean DB). If a note is left over from an earlier run, delete it with POST `note=""` and that `updated`.
  2. Bad input: (a) GET `?gid=abc` → 400 `bad_request`; (b) GET `?gid=999999999999` → 404 `not_found`; (c) iostest GET `?gid=<othergid>` → 403 `not_player`.
  3. Subscriber save: iostest POST `gid=<gid>`, `note="E2E-P1-SECRET <b>x</b> 😀"`, `updated=""` → 200 with the same note and a number `updated` = U1. GET → identical text (proves the `utf8mb4` round trip).
  4. Opponent isolation: graviton GET `?gid=<gid>` → 200 `{"note":"","canEdit":false,"updated":null}`. graviton POST `note="p2"` → 403 `subscribers_only`. Then make sure `E2E-P1-SECRET` is in none of graviton's game views: `/gameServer/tb/game?gid=<gid>&command=load&mobile`, `/gameServer/mobile/json/game.jsp?gid=<gid>`, `/gameServer/tbpgn.jsp?g=<gid>`. Also check that iostest's own game page does not contain it (the note only comes from the endpoint).
  5. Lapsed read-only: `update dsg_subscribers set paymentdate = now() - interval 2 year where transactionid='tbnote-e2e-a';`, then `HDEL pid:player <a>`. iostest GET → 200, note is still the E2E text, `canEdit:false`. POST `note=""`, `updated=U1` → 403 `subscribers_only`, and a later GET still returns the text. Restore: `paymentdate = now()` and `HDEL` again; GET shows `canEdit:true`.
  6. Conflict: iostest POST `note="device A"`, `updated=U1` → 200, `updated` = U2 > U1. POST `note="device B"`, `updated=U1` (stale) → 409 with `error:"conflict"`, `note:"device A"`, `updated:U2`. GET → still `device A`.
  7. Too long: POST 2001 × `a` with `updated=U2` → 400 `too_long`. POST 2000 × `a` → 200 (U3).
  8. Delete: POST `note=""`, `updated=U3` → 200 `{"note":"","canEdit":true,"updated":null}`. SQL `select count(*) from tb_note where gid=<gid>` → 0.
  9. Account deletion SQL (no real account deleted): insert `(<gid>, 999999998, 'x', 1)`, run `delete from tb_note where pid = 999999998; select row_count();` → 1. Task 4's unit tests cover the servlet wiring. Do **not** delete `iostest` or `graviton`.
  10. Expired session: GET `/gameServer/tb/note?gid=<gid>` with no credentials → the reply is not JSON (the `LoginFilter` login page). Record its status.

- [ ] **Step 4: Ask the owner for a browser check.** The local cert is self-signed, so Playwright can't load the page. Ask the owner to open `https://localhost/gameServer/tb/game?gid=<gid>&command=load&mobile` as iostest (subscriber) and as graviton. The owner checks: Notes opens; Save shows `Saved`; `<b>x</b>` shows as literal text; graviton sees the `Subscribe` line; a second tab's stale save shows the conflict line with the other text and keeps the typed text. Report the owner's answer verbatim.

- [ ] **Step 5: Clean up and report.** `delete from dsg_subscribers where transactionid='tbnote-e2e-a';`, `HDEL pid:player <a>`, and `delete from tb_note where gid=<gid>` (plus the pid-999999998 row if it is still there). Report the per-scenario evidence lines and name any scenario that did not run. `git -C … status --porcelain | grep '^??'` shows nothing from this plan. Delete `/private/tmp/claude-501/tb-notes/` only after the report is accepted.

---

## Deploy notes (production)

1. Apply `dsg_src/sql/2026-11-28-tb-note.sql` to the main **and** replica DBs (idempotent, `CREATE TABLE IF NOT EXISTS`). This must happen before the classes: `MySQLTBNoteStorer` fails on a missing table, so every Notes request would be a 500 and every account deletion would fail with `Database error.` (Task 4 blocks deletion when notes can't be deleted).
2. Deploy `WEB-INF/web.xml` together with the classes: rebuild the image (`Dockerfile:18` bakes `dsg_src/httpdocs/` incl. `WEB-INF/web.xml` into it; deploying classes alone does not register `/gameServer/tb/note`) and restart. Check that `contextInitialized(), created TBNoteStorer` is in `gameServer.log` and that GET `/gameServer/tb/note` with no `gid` is a JSON 400 for a logged-in user.
3. Then deploy `mobileGame.jsp` and `js/tbNotes.js`. The JSP does not reference the new classes, but before step 2 its Notes panel would only ever show the load error.
4. Then release the apps. Older apps never call the endpoint, and no existing payload changed.
5. Rollback: remove the JSP block, then the classes. Leave the table in place, because it holds players' notes.

## Self-review notes (writer)

- **Spec coverage:** Data → Task 1 (bigint ms per contract). Storer and no cache → Task 2. Endpoint, auth, GET/POST rules, 2000 limit, 409, any game state, no-store → Task 3. Account deletion → Task 4. Web three states, escaping, subscriptions link, 409 UX → Task 5. Anti-goal "no leak" → Task 3 `testOpponentSeesOnlyOwnNote`, Task 6 Steps 1 and 3.4. "Lapsed can read" (O1) → Task 3 and Task 6 scenario 5. Deploy order → Deploy notes. Kids (not copied) → nothing is built, and the grep proves it. iOS and Android are out of this plan.
- **Decisions this plan makes where spec and contract leave a choice:** compare-and-set (`insert` / conditional `update` / conditional `delete`) instead of the spec's `insert … on duplicate key update`, because a plain upsert cannot refuse a stale write atomically. Missing `note` param → 400 `bad_request`, so a broken client never deletes a note. Non-numeric `updated` → 409, so the client can recover with the server state. Unknown or guest caller → 403 `not_player`. Storage errors → 500 `{"error":"server_error"}` (outside the contract table; clients treat it as a generic error). A lapsed player cannot delete their note either: POST is subscriber-only. Account deletion is refused, and the account stays active, if the notes can't be deleted. Only an exact `""` deletes; whitespace-only text is stored.
