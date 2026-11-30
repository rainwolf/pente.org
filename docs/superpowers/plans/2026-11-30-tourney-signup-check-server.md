# Tournament "signed up" checkmark (server + website) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A logged-in player sees a coloured checkmark in front of every tournament they are signed up for on `/gameServer/tournaments/` (in-progress and upcoming lists only), and the mobile dashboard JSON tells the apps the same thing through a new `registered` boolean on each tournament entry. No visible text is added anywhere.

**Architecture:** One small server-side helper, `org.pente.gameServer.tourney.SignupCheck`, owns the "is this pid on the roster" test and the HTML for the web mark (colour, glyph, accessibility label). `IndexResponse.TournamentEntry` gains a `registered` field filled in `buildTournaments` from the roster list `getTourneyPlayerPids(eid)` (one cache read per listed tournament, the same call `tournamentConfirm.jsp:11` already uses). `tournaments/index.jsp` resolves the viewer's pid once, keeps the roster list each row already fetches for its player count, and prints `SignupCheck.webMark(...)` before the tournament link. No new storage method, no new query on the web page.

**Tech Stack:** Java 21 Tomcat webapp, Ant (`build.xml`), JUnit 3.7 `TestCase` run by `junit.textui.TestRunner`, Gson, JSP. E2E against the local docker stack with `curl -k` (run inside `ctx_execute`, since plain Bash `curl` is hook-blocked) or Python 3 `urllib`.

**Spec:** `/Users/waliedothman/mariposa/coding/pente.org-project/pente.org/docs/superpowers/specs/2026-11-30-tourney-signup-indicator-ideas.md`. Only its section "Owner decisions (2026-11-30)" (D1-D4) is binding. Its options A-D, recommendation and text badge ("✓ Signed up") are superseded: there is **no visible text** (D3). The mobile app changes (D1) are separate plans for `penteLive-iOS` and `penteLive-Android`; this plan only provides their data.

**Base:** branch `tourney-signup-check`, created from `main` at `2afa9c7`. Every `file:line` below was checked against that commit. Earlier edits shift lines in the same file, so match on the quoted code, not the number. Paths are relative to `/Users/waliedothman/mariposa/coding/pente.org-project/pente.org/`. `J/` means `dsg_src/java/org/pente/gameServer/`, `H/` means `dsg_src/httpdocs/gameServer/`.

## Global Constraints

- Repo `pente.org` only. Always `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org`. Commit with `-S`. No co-author or generated-by lines. Never stage `CLAUDE.md` or the untracked spec unless the owner asks; stage only files this plan names.
- Toolchain: `JAVA_HOME=/opt/homebrew/opt/openjdk@21/`, `ant` at `/opt/homebrew/bin/ant`. JUnit 3.7: **no `assertFalse`** (use `assertTrue(!x)`). Tests extend `junit.framework.TestCase` and have a `(String name)` constructor. Test classes live under a `test/` package dir (`build.xml:35` includes `**/test/**/*.java`).
- Never fetch-and-run packages (`npx`, `uvx`, `pipx run`, `bunx`, `pnpm dlx`). Use only installed tools; if a tool is missing, skip that check and say so.
- `TEST_ONE <FQCN>` means exactly:
  `rsync -urtd --exclude-from /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/exclude_compile.txt /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/dsg_src/java/ /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/deploy/ && env TMPDIR=/private/tmp/claude-501/tourney-check JAVA_HOME=/opt/homebrew/opt/openjdk@21/ ant -f /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/build.xml test-one -Dtest=<FQCN>`
  (`test-one` is `build.xml:324-330`.) Pass prints `OK (N tests)` then `BUILD SUCCESSFUL`. Failure prints `FAILURES!!!` or a `javac` error then `BUILD FAILED`. Route output through `ctx_execute` and grep `OK (|FAILURES|error:|BUILD`.
- Each new test class gets one block in the `test` target, placed right after the `MobileServerListFilterTest` block (`build.xml:265-268`):
  `<java classname="junit.textui.TestRunner" fork="true" failonerror="true"><classpath refid="test-classpath"/><arg value="<FQCN>"/></java>` (indented to match neighbours).
- Scratch, cookie jars and E2E files live only under `/private/tmp/claude-501/tourney-check/` (create it). `deploy/` and `deployClasses/` are gitignored build dirs. Before each commit, `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org status --porcelain | grep '^??'` lists nothing new except files this plan adds.
- Local stack is an isolated dev backend. `./justCompile` (fish script, repo root) compiles and restarts the `pente.org` container (no hot reload). `H/` is mounted live, so JSP edits are instant, but the JSP will not compile until the new `SignupCheck` class is deployed. Local https uses a self-signed cert: `curl -k`.
- Test-account credentials come from the gitignored `pente-react-native/.env.local` (`TEST_USER_A/_PASS` = iostest, `TEST_USER_B/_PASS` = graviton). Read them into variables; never print, log or commit them.
- **Visual contract (D1-D3), verbatim:**
  - Glyph: U+2713 CHECK MARK, the same glyph both app plans use. It has no emoji presentation, so CSS `color` applies and no variation selector is needed. Emitted as the HTML entity `&#x2713;` so page encoding cannot corrupt it.
  - Colour: orange when the tournament is upcoming, or in progress with 0 rounds (app status 1/2); green when in progress with rounds > 0 (app status 3). Values are the two constants in `SignupCheck` (see "Colours" below and Owner Questions 1-2).
  - Accessibility, non-visible: `role="img" aria-label="Signed up" title="Signed up"` on the span. No visible text.
  - Exact markup returned for a registered row: `<span class="tsignupcheck" style="color:#XXXXXX" role="img" aria-label="Signed up" title="Signed up">&#x2713;</span> ` (one trailing space). Unregistered or guest: empty string.
  - Past tournaments, the champions grid, guests: no change.
- JSON field name: `registered` (boolean, always present, `false` when not on the roster). Existing fields and their order are untouched. Old apps ignore it; new apps treat a missing field as `false` (D4).

### Colours (verified in app source)

| App | Orange | Green | Source |
|---|---|---|---|
| iOS | `[UIColor orangeColor]` = RGB(1.0, 0.5, 0.0) = `#FF8000` | `[UIColor greenColor]` = `#00FF00` | `penteLive-iOS/test1/GamesTableViewController.m:1393-1411` |
| Android | `R.color.orange` = `#ffa500` | `Color.GREEN` = `#00FF00` | `penteLive-Android/app/src/main/java/be/submanifold/pentelive/DashboardListAdapter.java:403-407`, `app/src/main/res/values/colors.xml:5` |

The two apps already disagree on orange, and the shared green `#00FF00` has about 1.4:1 contrast on the site's white page (WCAG, Web Content Accessibility Guidelines, asks 3:1 for graphical marks), so a thin checkmark in it is hard to see. Per the brief, the plan does **not** silently change it: the owner resolved this 2026-11-30: `ORANGE = "#FF8000"` (iOS value) and `GREEN = "#2b8a2e"` (the site's existing check green, `dsg_src/httpdocs/res/app.css:123-135`), both as named constants.

## Review Focus

1. **Guest and unknown viewer.** `me == null` (logged out) must render exactly as today: no mark, no exception, no extra `loadPlayer` call. Pid `0` must never count as registered even if a roster somehow holds 0. Pinned by `SignupCheckTest.testZeroPidNeverRegistered` and E2E scenario 3.
2. **long vs Long.** `List<Long>.contains(long)` autoboxes to `Long` and works; `contains(int)` would box to `Integer` and silently always be false. `SignupCheck.isRegistered` takes a `long` so every caller is forced through the right box. Pinned by `testRegisteredPidMatches`.
3. **Colour state mapping matches the apps.** Upcoming → orange; in progress, 0 rounds → orange; in progress, rounds > 0 → green. Same boundaries as `buildTournaments` status `t.getNumRounds() == 0 ? 2 : 3` (`J/mobile/IndexResponse.java:673`). Pinned by `SignupCheckTest` colour tests and the JSP review in Task 3.
4. **Emoji presentation.** The glyph must be U+2713 (no emoji form). U+2714 would need U+FE0E, or iOS Safari and some Android WebViews draw an emoji that ignores the colour. Pinned by `testMarkupExact`.
5. **No regression in the JSON.** Existing `TournamentEntry` fields keep their names and values. Pinned by `IndexResponseTournamentRegisteredTest.testExistingFieldsUnchanged`.

---

### Task 0: Branch

- [ ] **Step 1:** `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org rev-parse --verify tourney-signup-check`. If it fails: `git -C … checkout main && git -C … pull --ff-only && git -C … checkout -b tourney-signup-check`. If it exists: `git -C … checkout tourney-signup-check`. Expected: `git -C … branch --show-current` prints `tourney-signup-check`.
- [ ] **Step 2:** `mkdir -p /private/tmp/claude-501/tourney-check`.

---

### Task 1: `SignupCheck` helper (roster test + web mark)

**Files:**
- Create: `dsg_src/java/org/pente/gameServer/tourney/SignupCheck.java`
- Create: `dsg_src/java/org/pente/gameServer/tourney/test/SignupCheckTest.java`
- Modify: `build.xml` (add the test to the `test` target, after `MobileServerListFilterTest`)

**Interfaces:**
```java
package org.pente.gameServer.tourney;

public final class SignupCheck {
    public static final String ORANGE = "#FF8000"; // iOS UIColor.orangeColor; see plan Owner Question 2
    public static final String GREEN  = "#2b8a2e"; // owner decision 2026-11-30: darker web green (app #00FF00 illegible on white)
    private SignupCheck() {}

    /** True when pid > 0 and the roster contains it. Null roster is false. */
    public static boolean isRegistered(java.util.List<Long> rosterPids, long pid);

    /** "" when !registered; otherwise the exact span from the plan's visual contract.
     *  started == true means in progress with rounds > 0 (green); otherwise orange. */
    public static String webMark(boolean registered, boolean started);
}
```

- [ ] **Step 1: Write the failing test** `SignupCheckTest` (package `org.pente.gameServer.tourney.test`, JUnit 3 shape as `TourneyWithdrawTest`):
  - `testRegisteredPidMatches`: roster `[5L, 7L]`, pid `7L` → true; pid `8L` → false.
  - `testZeroPidNeverRegistered`: roster `[0L, 7L]`, pid `0L` → false.
  - `testNullRosterIsFalse`: `isRegistered(null, 7L)` → false.
  - `testUnregisteredIsEmpty`: `webMark(false, true)` and `webMark(false, false)` both equal `""`.
  - `testMarkupExact`: `webMark(true, false)` equals
    `"<span class=\"tsignupcheck\" style=\"color:" + SignupCheck.ORANGE + "\" role=\"img\" aria-label=\"Signed up\" title=\"Signed up\">&#x2713;</span> "`.
  - `testStartedIsGreen`: `webMark(true, true)` contains `"color:" + SignupCheck.GREEN + "\""` and not `SignupCheck.ORANGE`.
  - `testColourValues`: `assertEquals("#FF8000", SignupCheck.ORANGE); assertEquals("#2b8a2e", SignupCheck.GREEN);` (the one place to update if the owner picks other values).
  - `testNoVisibleText`: strip every `<...>` tag from `webMark(true, false)`, then trim: result equals `"&#x2713;"` (D3: nothing visible besides the glyph).
- [ ] **Step 2: Run** `TEST_ONE org.pente.gameServer.tourney.test.SignupCheckTest`. Expected: `javac` error `cannot find symbol ... SignupCheck`, `BUILD FAILED`.
- [ ] **Step 3: Implement** `SignupCheck` exactly per the interface. `isRegistered`: `return pid > 0 && rosterPids != null && rosterPids.contains(pid);` (autoboxes to `Long`). `webMark`: build the span with `started ? GREEN : ORANGE`. No other methods.
- [ ] **Step 4: Run** `TEST_ONE org.pente.gameServer.tourney.test.SignupCheckTest`. Expected: `OK (8 tests)`, `BUILD SUCCESSFUL`.
- [ ] **Step 5:** Add the `SignupCheckTest` block to the `test` target per Global Constraints.
- [ ] **Step 6: Commit.** `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org add dsg_src/java/org/pente/gameServer/tourney/SignupCheck.java dsg_src/java/org/pente/gameServer/tourney/test/SignupCheckTest.java build.xml && git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org commit -S -m "Add SignupCheck: roster test and web checkmark markup"`

---

### Task 2: `registered` on the mobile dashboard JSON

**Files:**
- Modify: `J/mobile/IndexResponse.java` — `TournamentEntry` (`:237-257`) and `buildTournaments` (`:657-678`)
- Create: `J/mobile/test/IndexResponseTournamentRegisteredTest.java`
- Modify: `build.xml` (test block after `SignupCheckTest`)

**Interfaces:**
```java
public static class TournamentEntry {
    public final String name;
    public final long eventId;
    public final int numRounds;
    public final String gameName;
    public final int status;      // unchanged: 1 upcoming, 2 current no rounds, 3 current
    public final String date;
    /** True when the requesting player is on this tournament's roster (getTourneyPlayerPids). */
    public final boolean registered;

    TournamentEntry(String name, long eventId, int numRounds,
                    String gameName, int status, String date, boolean registered);
}
```
The 6-arg constructor is replaced (its only caller is `buildTournaments`; verify with `grep -rn "new TournamentEntry" dsg_src` before editing — at `2afa9c7` the only hits are `IndexResponse.java:661` and `:670`).

- [ ] **Step 1: Write the failing test** `IndexResponseTournamentRegisteredTest` (package `org.pente.gameServer.mobile.test`, JUnit 3 shape as `IndexResponseGameIdTest`). It drives the private `Builder.buildTournaments(DateFormat)` by reflection, with real collaborators and no DB:
  - Storer: `new org.pente.gameServer.tourney.test.InMemoryTourneyStorer()` (real `insertTourney`, `getTourney`, `addPlayerToTourney`, `getTourneyPlayerPids`).
  - Player: `SimpleDSGPlayerData p = new SimpleDSGPlayerData(); p.setPlayerID(7L);`
  - Tourneys (each with `setEventID`, `setName`, `setGame(GridStateFactory.TB_PENTE)`, `setSignupEndDate(new Date())`, `setStartDate(new Date())`, then `storer.insertTourney(t)`):
    - `101` "Up In" (upcoming), `storer.addPlayerToTourney(7L, 101)`
    - `102` "Up Out" (upcoming), `storer.addPlayerToTourney(9L, 102)`
    - `201` "Cur In" (current, `t.addRound(new TourneyRound(1))` before insert), `storer.addPlayerToTourney(7L, 201)`
    - `202` "Cur Out" (current, no rounds), no players
  - Builder: `new IndexResponse.Builder(p, "tester", null, null, storer, current).setUpcomingTournies(upcoming)` where `upcoming` = list of `new Tourney(101)`, `new Tourney(102)` and `current` = `new Tourney(201)`, `new Tourney(202)` (the builder re-reads each via `getTourney`, like production). `Method m = IndexResponse.Builder.class.getDeclaredMethod("buildTournaments", DateFormat.class); m.setAccessible(true);` call with `new SimpleDateFormat("MM/dd/yyyy")`; result is `List<IndexResponse.TournamentEntry>`.
  - `testRegisteredFlags`: entries in order 101, 102, 201, 202 have `registered` true, false, true, false (read via `TournamentEntry.class.getField("registered").getBoolean(e)` so the test compiles, then fails, before the field exists — expect `NoSuchFieldException` as the red).
  - `testJsonCarriesRegistered`: `new Gson().toJson(entry)` for 101 parses to an object with `registered` `true`; for 102 `has("registered")` and is `false` (field always present).
  - `testExistingFieldsUnchanged`: for 201, JSON `status == 3`, `numRounds == 1`, `eventId == 201`, `name == "Cur In"`, `gameName` starts with `"tb-"`; for 202 `status == 2`; for 101 `status == 1`.
  - Unwrap `InvocationTargetException` and rethrow its cause so a real failure is readable.
- [ ] **Step 2: Run** `TEST_ONE org.pente.gameServer.mobile.test.IndexResponseTournamentRegisteredTest`. Expected: `FAILURES!!!` with `NoSuchFieldException: registered` in `testRegisteredFlags` and the `has("registered")` assertion failing in `testJsonCarriesRegistered`; `testExistingFieldsUnchanged` passes. If the setup itself throws (e.g. `GridStateFactory` static init or the `InMemoryTourneyStorer` clone helper), fix the test setup first; do not weaken the assertions.
- [ ] **Step 3: Implement.** Add the field and 7-arg constructor per the interface. In `buildTournaments`, before the loops: `long myPid = playerData.getPlayerID();`. In each loop pass `SignupCheck.isRegistered(tourneyStorer.getTourneyPlayerPids(t.getEventID()), myPid)` as the last argument. Add `import org.pente.gameServer.tourney.SignupCheck;` if the file does not already import `org.pente.gameServer.tourney.*`. Leave the `status` javadoc and everything else untouched.
- [ ] **Step 4: Run** the same `TEST_ONE`. Expected: `OK (3 tests)`. Then `TEST_ONE org.pente.gameServer.mobile.test.IndexResponseGameIdTest` → `OK (3 tests)` (no regression in the sibling entry types).
- [ ] **Step 5:** Add the test block to `build.xml` after `SignupCheckTest`.
- [ ] **Step 6: Commit.** `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org add dsg_src/java/org/pente/gameServer/mobile/IndexResponse.java dsg_src/java/org/pente/gameServer/mobile/test/IndexResponseTournamentRegisteredTest.java build.xml && git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org commit -S -m "Mobile dashboard JSON: add registered flag to tournament entries"`

---

### Task 3: Checkmark on `tournaments/index.jsp` + local E2E

**Files:**
- Modify: `H/tournaments/index.jsp` — after the `begin.jsp` include (`:94`), in-progress rows (`:123-134`), upcoming rows (`:158-162`). Past tournaments and champions grid untouched.

JSP has no unit-test harness in this repo; its logic is the already-tested `SignupCheck`, so this task verifies by E2E on the local stack.

- [ ] **Step 1: Resolve the viewer pid once.** Directly after `<%@ include file="../begin.jsp" %>` add a scriptlet:
```jsp
<%
   long signupCheckPid = 0;
   if (me != null) {
      DSGPlayerData signupCheckPlayer = dsgPlayerStorer.loadPlayer(me);
      if (signupCheckPlayer != null) {
         signupCheckPid = signupCheckPlayer.getPlayerID();
      }
   }
%>
```
`me` is set at `H/begin.jsp:50` (null for guests), `dsgPlayerStorer` at `H/begin.jsp:23`/`:36`, and `begin.jsp` imports `org.pente.gameServer.core.*` (`DSGPlayerData`). `index.jsp:1` already imports `org.pente.gameServer.tourney.*`, so `SignupCheck` needs no import. The `signupCheck*` names avoid colliding with variables in the included `begin.jsp`/`rightAd.jsp` (grep confirmed no `signupCheck` there).
- [ ] **Step 2: In-progress rows.** In both branches, hoist the roster fetch above the `<b><a ...>` line, keep it in a variable, and print the mark between `<b>` and `<a`. Rounds > 0 branch (currently `:124-126`) becomes:
```jsp
            <% List<Long> rosterPids = tourneyStorer.getTourneyPlayerPids(d.getEventID());
               int numPlayers = rosterPids.size(); %>
         <b><%= SignupCheck.webMark(SignupCheck.isRegistered(rosterPids, signupCheckPid), true) %><a href="statusRound.jsp?eid=<%= t.getEventID() %>&round=<%= t.getNumRounds() %>">
            <%= t.getName() %>
```
  The 0-rounds branch (`:130-132`) is identical except the `status.jsp?eid=` link and `webMark(..., false)` (orange). The rest of each line (`</a> (Live/Turn-Based tournament ...`) is unchanged.
- [ ] **Step 3: Upcoming rows** (`:158-160`): same hoist, `webMark(..., false)` (orange), link `tournamentConfirm.jsp?eid=` unchanged.
- [ ] **Step 4: Static check.** `grep -n "getTourneyPlayerPids\|SignupCheck" /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/dsg_src/httpdocs/gameServer/tournaments/index.jsp` shows exactly 3 `getTourneyPlayerPids` calls (no new round-trip) and 3 `webMark` calls: two with `false` (in-progress 0 rounds, upcoming) and one with `true` (in-progress rounds > 0). No change below `Upcoming Tournaments`' closing `</tr>` (`git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org diff --stat` shows only `index.jsp`).
- [ ] **Step 5: Deploy locally.** From `/Users/waliedothman/mariposa/coding/pente.org-project/pente.org`: `./justCompile` (deploys `SignupCheck` and the `IndexResponse` change, restarts the container). Expected: `BUILD SUCCESSFUL` and a restart line. Wait until `https://localhost/gameServer/tournaments/` answers 200.
- [ ] **Step 6: Fixture.** Find a local tournament per section (SQL via `docker compose -f /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/docker-compose.yml exec -T main_db sh -c 'mariadb -uroot -p"$MYSQL_ROOT_PASSWORD" dsg'`, stdin): `SELECT event_id, status, signup_end_date, start_date FROM dsg_tournament_detail WHERE status <> 'C' ORDER BY event_id DESC LIMIT 20;` and the iostest pid from `dsg_player`. You need: one upcoming tournament with signup open, ideally one in progress with rounds and one in progress with 0 rounds (cross-check against what the page lists). Sign iostest up to the upcoming one through the real page so the cache is updated: log in (POST `name2`, `password2` to `/gameServer/index.jsp` with a cookie jar in the scratch dir), then GET `/gameServer/tournaments/tournamentSignup.jsp?eid=<eid>&rules=1` (`rules` must be non-null, `tournamentSignup.jsp:11`). Record which eids iostest was already on before you started (`SELECT event_id FROM dsg_tournament_player WHERE pid=<iostest pid>;`), so cleanup restores exactly that. Only sign up to upcoming tournaments whose signup is still open: withdraw (Step 10) only works while registration is open (`tournamentWithdraw.jsp:38`, `TourneyWithdraw.isRegistrationOpen`). If no tournament in some state exists locally, note that state as "not exercised locally" in the report; do not create tournaments by SQL.
- [ ] **Step 7: E2E — web.** Fetch `/gameServer/tournaments/` three ways and save each HTML to the scratch dir:
  1. iostest (registered): every tournament iostest is on in the in-progress/upcoming lists is preceded by `<span class="tsignupcheck" style="color:#FF8000"` (upcoming, 0-round) or `color:#2b8a2e` (rounds > 0), each with `&#x2713;`; tournaments iostest is not on have no `tsignupcheck`. Count of `tsignupcheck` equals the number of listed (non-past) tournaments iostest is on per the roster table (`SELECT event_id FROM dsg_tournament_player WHERE pid=<iostest pid>;`).
  2. graviton (assume not on those tournaments; check `SELECT event_id FROM dsg_tournament_player WHERE pid=<graviton pid>;`): zero `tsignupcheck` unless graviton is on one, then only those.
  3. Logged out (fresh cookie jar): zero `tsignupcheck`, HTTP 200, page otherwise identical in structure (same tournament links).
  In all three, the text `Signed up` appears only inside `aria-label`/`title` attributes (grep the tag-stripped text: no `Signed up`). Also check the container log (`docker compose -f /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/docker-compose.yml logs --since 5m pente.org` through `ctx_execute`) has no JSP compile error or exception for `tournaments/index.jsp`.
- [ ] **Step 8: E2E — mobile JSON.** POST `name`/`password` (iostest) to `/gameServer/mobile/json/index.jsp` (params read at `H/mobile/json/index.jsp:18`, `:23`). Parse JSON: every `tournaments[]` entry has a boolean `registered`; it is `true` exactly for the eids iostest is on. Repeat for graviton.
- [ ] **Step 9: Visual spot check at iPhone width (non-blocking).** iOS opens `/gameServer/tournaments/` in its WebView (`penteLive-iOS/test1/GamesTableViewController.m:2271-2316`), so the phone view is what most app users see. Take one screenshot of the logged-in page at iPhone width (e.g. the iOS simulator with `development=true` pointing at the local stack, or a desktop browser at 390 px (pixels) wide; Playwright fails on the self-signed cert, per memory) and save it in the scratch dir for the owner, to confirm both colours read well on white. The site is light-only (no `prefers-color-scheme`), so dark mode is not in scope. If no screenshot can be taken, report "iPhone-width view not exercised". Not a blocker.
- [ ] **Step 10: Cleanup.** Withdraw iostest from any tournament Step 6 added with a logged-in **POST** (a GET only shows the confirm page and withdraws nobody: `tournamentWithdraw.jsp:42` removes only when `isPost && result == OK`): POST `eid=<eid>` to `/gameServer/tournaments/tournamentWithdraw.jsp` with iostest's cookie jar and header `Origin: https://localhost` (lines 26-30 return 403 unless the Origin/Referer host equals the server name, `KidsServlet.sameOrigin`). Check the response is not 403, does not contain the `Withdraw from` confirm form, and shows the withdrawn message. Then confirm with `SELECT event_id FROM dsg_tournament_player WHERE pid=<iostest pid>;` that the roster matches the recorded "before" state. If a withdraw still fails, remove the player through the storer (`removePlayerFromTourney`, so the Redis roster cache stays in step), never by SQL, and report it. `rm -rf /private/tmp/claude-501/tourney-check` at the end of the task. `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org status --porcelain | grep '^??'` shows nothing new.
- [ ] **Step 11: Full unit suite.** `TEST_ALL` = same rsync, then `env TMPDIR=… JAVA_HOME=… ant -f /Users/waliedothman/mariposa/coding/pente.org-project/pente.org/build.xml test`. Expected: `BUILD SUCCESSFUL` with both new classes printing `OK`.
- [ ] **Step 12: Commit.** `git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org add dsg_src/httpdocs/gameServer/tournaments/index.jsp && git -C /Users/waliedothman/mariposa/coding/pente.org-project/pente.org commit -S -m "Tournaments page: checkmark before tournaments the viewer signed up for"`

---

## Deploy notes (production — owner confirms each step)

- **Classes before JSPs (only when hot-copying).** `tournaments/index.jsp` references the new `SignupCheck` class; if the JSP lands first the page fails to compile (HTTP 500) for everyone. If deploying by copying files, deploy the compiled classes (`SignupCheck` and `IndexResponse`) and restart first, then the JSP. With an image rebuild, classes and JSPs ship together and the order is automatic.
- **Server before app releases.** The iOS and Android changes (D1, separate plans) read `registered`; ship this server first. Old apps ignore the new field; new apps on an old server see it missing and treat it as false (no checkmark, dot as today).
- No SQL migration, no cache key change: `registered` is computed from the existing `EID_TO_TOURNEY_PLAYER_PIDS` cache / `dsg_tournament_player` table.
- **Notes for the app plans (D1).** Both app plans use U+2713, one UTF-16 unit, so the existing (0,1) font/colour ranges stay correct. Keep the two spaces after the glyph.

## Owner Questions (RESOLVED 2026-11-30: web GREEN = #2b8a2e, ORANGE = #FF8000)

1. **Green on white.** Both apps use pure `#00FF00` (iOS `greenColor`, Android `Color.GREEN`). On the white web page it is about 1.4:1 contrast and a thin ✓ in it is hard to see. Default: keep `#00FF00` to match the apps as asked. Recommendation: a darker web green such as `#2b8a2e` (already the site's check green, `dsg_src/httpdocs/res/app.css:123-135`), changing only `SignupCheck.GREEN` and its test. This matters most in the iOS app, which shows this page in a WebView on a phone screen; Task 3 Step 9's iPhone-width screenshot is there to judge it.
2. **Which orange.** iOS draws `#FF8000` (`UIColor orangeColor`), Android `#FFA500` (`R.color.orange`). The web can match only one. Default: `#FF8000` (iOS; the darker, more legible on white).
