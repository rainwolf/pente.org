# Tournament "signed up" indicator: design notes (draft, not approved)

Source request: forum thread 233710 (2yax2022, 2026-11-24): "It would be great if on the tournament page (/gameServer/tournaments/) indicated whether I have already signed up for a tournament."

# "Signed up" indicator for tournament lists: design across web, iOS and Android

I checked the claims below in the source. Paths are relative to `/Users/waliedothman/mariposa/coding/pente.org-project`. I edited nothing.

## Owner decisions (2026-11-30) — these override the options and recommendation below

- D1 Mobile apps (iOS + Android dashboard tournament rows): when the player is registered, REPLACE the status dot (iOS U+25CF, Android U+2B24) with a checkmark glyph in the SAME colour the dot would have had (orange for tournamentState "1"/"2", green for "3"). Unregistered rows keep the dot exactly as today.
- D2 Web /gameServer/tournaments/index.jsp: when the logged-in player is registered, PRECEDE the tournament name with a checkmark in the same colour scheme (orange = upcoming, and in-progress with 0 rounds; green = in-progress with rounds > 0, mirroring app states 1/2 vs 3). Unregistered rows and guests: no change. Past tournaments: no change.
- D3 No additional visible text anywhere. (Non-visible accessibility labels — VoiceOver/TalkBack label, HTML title/aria-label — are allowed so the cue is not colour-only for screen readers.)
- D4 Data: one new `registered` boolean on the mobile dashboard JSON `TournamentEntry`, computed via `getTourneyPlayerPids(eid).contains(pid)`; web reuses the roster list each row already fetches. Server deploys before app releases; old apps ignore the field, new apps treat a missing field as false.

## 1. Data plan

The roster lookup already exists and stays cache-consistent. `CacheTourneyStorer.getTourneyPlayerPids(eid)` (`pente.org/dsg_src/java/org/pente/gameServer/tourney/CacheTourneyStorer.java:389-394`) reads Redis first and falls back to `MySQLTourneyStorer:523`. Signup and withdraw write the cache back (`:352-362`, `:368-374`). `tournamentConfirm.jsp:11` and `:63` already use `getTourneyPlayerPids(eid).contains(pid)` as the "signed up" test, so every surface should reuse it.

- **Web `tournaments/index.jsp`**
  - After the `begin.jsp` include (`:94`), resolve the pid once: `me` comes from `begin.jsp:50`, then `dsgPlayerStorer.loadPlayer(me).getPlayerID()`, guarded by `me != null`. `dsgPlayerStorer` is declared at `begin.jsp:23`.
  - Each row already fetches the roster for its count: in-progress rows at `:125` and `:131`, upcoming rows at `:159`. Keep that list in a variable and call `.contains(myPid)` on it, so there is no extra round-trip.
  - `getPlayerID()` returns a primitive `long` (`DSGPlayerData.java:30`), and the list is `List<Long>`. `contains` autoboxes the `long` to `Long`, so the comparison works, the same way it does at `tournamentConfirm.jsp:63`.
- **Mobile JSON (feeds both apps)**
  - Add `public final boolean registered` to `TournamentEntry` (`pente.org/dsg_src/java/org/pente/gameServer/mobile/IndexResponse.java:237-258`).
  - In `buildTournaments` (`:657-678`), set it from `tourneyStorer.getTourneyPlayerPids(eid).contains(playerData.getPlayerID())` for both loops. The builder already holds `playerData` (`:295`) and `tourneyStorer` (`:299`).
  - This costs one cache read per listed tournament.
- **iOS**
  - Add `let registered: Bool?` to `WireTournament` (`penteLive-iOS/test1/Dashboard/DashboardWire.swift:80-87`). It decodes as nil from an old server.
  - Map it in `DashboardMapping.swift:146-155`, add a `BOOL registered` to `Tournament` (`PentePlayer.h:82-88`), and render it in `GamesTableViewController.m:1388-1420`.
- **Android**
  - Add `public boolean registered` to `JsonModels.TournamentEntry` (`penteLive-Android/app/src/main/java/be/submanifold/pentelive/JsonModels.java:109`). Gson defaults it to false.
  - Pass it through `PentePlayer.java:371-374` into `Tournament`, adding it to the constructor and the Parcel read/write.
  - Render it in `DashboardListAdapter.java:324-336` and `:403-409`.
- **React apps:** none of them list tournaments, so there is no work there.

## 2. Indicator options

**A. Text badge "✓ Signed up" after the row (recommended)**
- **Web:** after the `(… N players)` text, add `<span class="tsignedup" title="You are signed up">✓ Signed up</span>` in bold green `#2b8a2e`. That green is the one in `res/app.css:123-135`, and the site is light-only. The span wraps inline, so it is safe in the mobile shell.
- **iOS:** the subtitle label is fixed at 18 pt high (`:4689-4695`) and already holds a date, so append to the title instead. Use `" ✓"` plus a small SF Symbol `checkmark.circle.fill` tinted `systemGreenColor`. Text and symbol carry the meaning, so it isn't colour-only.
  - The cell should get `accessibilityLabel` = "…, signed up".
  - `systemGreen` adapts to dark mode. The existing `greenColor` and `orangeColor` dots (`:1393-1411`) do not.
  - The 22 pt title truncates long names on iPhone, so the check should sit before the name, after the dot, so it is never cut. iPad has room.
- **Android:** `mainText = "\u2B24 ✓ " + name`, plus a `contentDescription` built from the "signed up" string. Use a green with a `values-night` override.
- **Strings:** new localized entries in iOS `.strings` files and Android `values/` and `values-de/`.
- **Effort:** web S, server JSON S, iOS S, Android S.
- **Risk:** a check could be read as "completed". The word "Signed up" on web, and the accessibility label in the apps, resolve that.

**B. Detail-line suffix in the apps ("Registration is open until X · You're signed up")**
- **Web:** same as A.
- **Apps:** clearest wording, but the iOS subtitle is 18 pt with hand-set frames and truncates on iPhone. Android wraps more readily.
- **Effort:** iOS M, because it needs a layout change and testing on both iPhone and iPad.
- **Risk:** truncation hides the cue. A shorter variant swaps the whole detail line to "Signed up · starts X".

**C. "My tournaments" section at the top of web `index.jsp`**
- **Web:** a short list of tournaments I'm in, above "Tournaments in Progress". It is very discoverable, but it duplicates rows.
- **Apps:** sort registered rows first instead of adding a section.
- **Effort:** web M, apps S if done by sorting.
- **Risk:** in-progress tournaments where the player has been eliminated still show, because the roster is kept. It also changes the layout of a page users know.

**D. Row tint or status-dot colour**
- **Web, iOS and Android:** a third dot colour (e.g. blue) or a light row background.
- **Effort:** smallest.
- **Risk:** colour-only, which fails accessibility. The dot already encodes status, and Android already tints rows (`Color.rgb(222,236,222)`), so it would conflict. Rejected as a standalone option; usable on top of A.

The confirm page `tournamentConfirm.jsp:63-70` already shows the signed-up text and a Withdraw button. It needs no change and works as the destination of option A.

## 3. Recommendation

Option A on all three platforms, with one server JSON field and an optional sort-registered-first in the apps.
- It reuses the existing check (`tournamentConfirm.jsp:63`) and the roster list `index.jsp` already fetches, so it adds no query on web.
- It isn't colour-only, and it fits the app rows without layout changes.
- The wording mirrors "You are currently signed up".
- Deploy order: server first. Old apps ignore the extra field, and new iOS builds handle a missing field as nil.

## 4. Edge cases

- **Logged-out visitors:** `me == null`, so skip the pid lookup and show no badge. The apps always authenticate.
- **Signup closed but registered (status 2):** the roster check still applies, so show the badge on in-progress rows too. For rows that have started, wording "You're playing" or "Entered" fits better.
- **In-progress tournaments:** the roster is kept even after elimination, and `CacheTourneyStorer:434-450` removes players only in specific flows. So "Signed up" means "entered", not "still alive". Showing alive or eliminated would need match data and is out of scope.
- **Withdrawn:** `removePlayerFromTourney` updates the cache (`:368-374`), so the badge disappears on the next page load. The apps update on the next dashboard refresh.
- **Waitlist and sections:** the roster is flat per tournament. Sections are created at bracket time (`Tourney.java:270-276`), and I found no waitlist concept, so one boolean is enough.
- **Kids accounts:** I found no kid gating in `tournamentSignup.jsp`. A kid's own dashboard works the same way. Whether a parent viewing should see the kid's registrations is an open question.
- **Caching:** `tournaments/index.jsp` sends no-cache headers via `begin.jsp:43-46`. Redis can go stale only if a direct-SQL roster edit bypasses the storer. `:116` and `:850` invalidate or remove the key, so admin flows through the storer are fine.
- **Completed tournaments:** a badge isn't needed there. That list shows winners, and `getTourneyPlayerPids` isn't called for those rows.

## 5. Open questions for the owner

1. On in-progress rows, should it read "Signed up" or something like "Entered / Playing", and should eliminated players lose it? Elimination needs extra data.
2. Should the apps sort registered tournaments to the top?
3. iOS opens web `index.jsp`, which doesn't use the mobile shell. Should that page opt in (`mobileShell` plus `table.appscroll` for the champions grid) as part of this work, or stay out of scope?
4. Should parents see a kid's tournament registrations?

---

# Appendix: surface maps

## server-web

Paths are relative to `pente.org/dsg_src/` (`J/` = `java/org/pente/gameServer/`, `T/` = `httpdocs/gameServer/tournaments/`). I made no edits.

## Surfaces where a user browses tournaments

| # | Surface | What it shows | Data source | Rendering |
|---|---|---|---|---|
| 1 | `T/index.jsp` (the page in the request) | "Tournaments in Progress", "Upcoming Tournaments" and "Past Tournaments", plus a champions grid. | `getUpcomingTournies()`, `getCurrentTournies()` and `getCompletedTournies()` (:9-11). Each row calls `getTourney(eid)` (:121, :156). Player count is `getTourneyPlayerPids(eid).size()` (:125, :131, :159). | Plain `<b><a>name</a> (Live/Turn-Based tournament, N players)<br>` lines (:124-134, :158-162). Upcoming rows link to `tournamentConfirm.jsp` (:158). In-progress rows link to `statusRound.jsp` or `status.jsp`. Past rows list "(winner: …)" (:488-491). |
| 2 | `T/tournamentConfirm.jsp` | Upcoming-tournament detail plus the signup or withdraw form. | Loads `tournamentPlayers = getTourneyPlayerPids(eid)` (:11). Already checks `tournamentPlayers.contains(dsgPlayerData.getPlayerID())` (:63) and prints "You are currently signed up for this tournament." (:64). | Mobile shell (:34). Includes `tourneyDetails.jsp` (:51). |
| 3 | `T/tournamentSignup.jsp` and `T/tournamentWithdraw.jsp` | Post-action result pages. | `addPlayerToTourney(pid, eid)` (signup :23). | Both opt in to `mobileShell` (signup :30, withdraw :48). |
| 4 | `T/status.jsp`, `T/statusRound.jsp` (and `statusRoundRobin/Swiss/SingleElim/DoubleElim`) | In-progress and finished brackets. | Tourney and match data. | Both opt in to `mobileShell` (status :17, statusRound :30). |
| 5 | `gameServer/index.jsp` (home page) | Only a count blurb, "(N ongoing, M upcoming)" (:370-382), plus a "(Tournament)" tag on games. | `currentTournies` and `upcomingTournies` (:47-49). | Links to `/gameServer/tournaments`. It has no per-tournament list. |
| 6 | Mobile dashboard JSON, `httpdocs/gameServer/mobile/json/index.jsp` | The apps' tournaments section. | `IndexResponse.buildTournaments` (`J/mobile/IndexResponse.java:657-678`). Upcoming come from `setUpcomingTournies(getUpcomingTournies())` (json/index.jsp:269) and current from `getCurrentTournies()` (:82). | `TournamentEntry {name, eventId, numRounds, gameName, status, date}` (IndexResponse.java:237-258). Status 1 is upcoming, 2 is in progress with no rounds, 3 is in progress with rounds (:243). No registration flag. |
| 7 | App tournaments section | Android: `MainActivity.java:113-132`. iOS: `GamesTableViewController.m:836-839, 1374, 1869`. | The JSON from #6. | Android row tap opens a `WebViewActivity`: status 1 goes to `tournamentConfirm.jsp`, 2 to `status.jsp`, otherwise `statusRound.jsp`. iOS links to `…/gameServer/tournaments/` at `GamesTableViewController.m:2271-2316`. |

Two other places use tournaments:
- The legacy mobile text dashboard `mobile/index.jsp` only uses `currentTournies` to tag games as "Tournament" (:82, :442-455).
- `tourneyAd.jsp` is hard-coded to tournament 1160, an old ad.

The phrase "dashboard/home page tournament listing" therefore means surfaces 5 and 6. Only surface 6 lists individual tournaments.

## Where the player identity is known
- `T/index.jsp` includes `../begin.jsp` (:94). `begin.jsp:50` sets `String me = (String) request.getAttribute("name")`, which is null for guests. `dsgPlayerStorer` is also declared there (:23, :36).
- `tourneyDetails.jsp:5-9` already uses `me` and `loadPlayer(me)`. `tournamentConfirm.jsp:38-42` does the same and gets the pid with `dsgPlayerData.getPlayerID()`.
- `index.jsp` calls `getTourneyPlayerPids` for every upcoming and in-progress row to get the count, so the registration check there needs no new query.
- The mobile JSON builder already receives `dsgPlayerData` and `name` in its constructor (json/index.jsp:264). It also knows the pid.

## Cheapest data hook
- **Web `index.jsp`:** resolve the player's pid once, then add `pids.contains(myPid)` next to the existing `getTourneyPlayerPids(eid)` call in each row loop. That list is already fetched for the count, so there is no new storage method and no extra DB or Redis round-trip.
- **Cache behaviour:** `CacheTourneyStorer.getTourneyPlayerPids` reads from Redis (`EID_TO_TOURNEY_PLAYER_PIDS`) and falls back to MySQL (`dsg_tournament_player`) (`J/tourney/CacheTourneyStorer.java`, near :378). Signup and withdraw update that cache (`addPlayerToTourney` and `removePlayerFromTourney`, ~:340-372). A new badge will therefore be consistent with `tournamentConfirm.jsp`.
- **Mobile JSON:** add `boolean registered` to `TournamentEntry` (IndexResponse.java:237). `buildTournaments` (:657) would set it from `tourneyStorer.getTourneyPlayerPids(eid).contains(playerPid)`, for upcoming entries and probably for current ones too. The Android `Tournament.java` model and the iOS tournament model would need the new field.
- **Gap, active tournaments:** whether a registered player is still alive in a bracket is a different question. In-progress "registered" still comes from the same pid list, because `dsg_tournament_player` keeps the roster. Elimination state would need match or round data.

## Reusable visual vocabulary
- **Crown images:** `crown.jspf:1-21`, with `/gameServer/images/crown.gif`, `scrown.gif`, `bcrown.gif` and `kothcrown*.png`. These mean champion or winner, so reusing them for "signed up" would be misleading.
- **Winner marker:** `tourneyDetails.jsp:91-95`, bold text plus crown. Prize icons are at :124-130.
- **Text pattern:** the existing "You are currently signed up for this tournament." (`tournamentConfirm.jsp:64`) is the right wording to mirror.
- **Colours:** the site uses `bgColor1` and `linkColor` from `colors.jspf` (e.g. `index.jsp:201`). There are no CSS badge or pill classes in `res/app.css`. The only coloured assets there are the green `#2b8a2e` checkbox and radio SVG (`app.css:123-135`), which is a ready-made green-check idea.
- **Suggested marker:** a "✓ Registered" span, either a green-check inline SVG in the style of `app.css` or a plain text marker. Text is lowest-risk because the pages are built from legacy `<font>` tags and tables.

## Theme and device constraints
- **Dark mode:** I found no `prefers-color-scheme` or dark styles in `httpdocs/res`, `begin.jsp`, `top.jsp` or `style2.css`. The site is light-only with fixed colours, so a fixed green is safe. Avoid colour as the only signal, so use text or an icon plus a title or alt attribute.
- **Mobile shell opt-in:** `top.jsp:25-28` enables `body.app` styling only when `pageContext.mobileShell` is true and `AppClient.isApp(userAgent)` is true. The user agent must contain `penteLive-Android` or `penteLive-iOS` (`J/server/AppClient.java:9-12`). `T/index.jsp` does not opt in, because it never sets `mobileShell` (grep shows no match in `index.jsp`). Its tables use fixed `width="80%"` and 125 px avatars, so they would be cramped in a phone WebView.
- **Effect on apps:** the apps never open `index.jsp` on Android. On iOS the "tournaments" links point at `/gameServer/tournaments/` (`GamesTableViewController.m:2271-2316`), so iOS users do land on `index.jsp`. If that page matters in-app, the plan needs `index.jsp` to opt in. That in turn needs the champions grid to be scroll-safe, using the `table.appscroll` class that `app.css:63-75` provides for wide tables.
- **iPhone and iPad:** the shell uses `width=device-width` and 15 px text. Touch targets are at least 44 px (`app.css:98-105`). A badge should wrap and stay inline, without fixed widths. Per the project guideline it must work on iPhone and iPad.
- **Native app lists:** a new `registered` field is a server change that must deploy before the apps use it. Per your memory notes, server first, then app releases. Old app builds ignore the extra JSON field.

## ios

**iOS survey: tournament surfaces, and whether signed-up status is already available**

All paths are under `/Users/waliedothman/mariposa/coding/pente.org-project/penteLive-iOS/test1/`.

**Bottom line**
- iOS has no tournament browser. The only native tournament UI is one collapsible section on the home dashboard (`GamesTableViewController.m`).
- That section lists only tournaments the server sends in the dashboard JSON. The wire model carries no signed-up or registered field (`Dashboard/DashboardWire.swift:80-87`).
- I have not read the server JSP, so I can't say whether the list is already filtered to the player. The `tournamentState` 1 and 2 rows are the open and closed-registration tournaments, but whether they are all tournaments or only the player's is unknown from this repo.
- A new field would have to come from the server. If the field is optional, older app builds ignore it and keep working.

**Surfaces**
1. **Tournaments section on the dashboard**, `TOURNAMENTSSECTION = 5` (`GamesTableViewController.m:40`).
   - Row count comes from `[self.player tournaments]` (`:835-839`). The header reads "tournaments (%lu)" (`:1867-1870`). Collapse state is persisted (`:167`, `:1597-1601`).
   - Cell rendering is at `:1372-1425`. It uses a subtitle-style `GameTableViewCell` with reuse id `"tournament"`.
   - The title is an attributed string `"● name - (game)"`. The leading `●` is bold 18 pt and tinted by status. The game name is rendered at 14 pt.
   - Status colors: state 2 (registration closed) and state 1 (registration open) are both `orangeColor` (`:1393`, `:1400`). Any other state (started) is `greenColor` (`:1411`).
   - The subtitle text is "Registration closed. Starts %@", "Registration is open until %@", or "Tournament started. Current round: %@". The accessory is a disclosure indicator (`:1419`).
   - Cell layout is hand-framed for reuse id `"tournament"` (`:4689-4695`): text label height 22, detail label at y=24 with height 18. A badge must fit this layout or the layout code must change.
2. **Row tap opens a web view** (`GamesTableViewController.m:2266-2328`), pushing `PenteWebViewController` with the user's credentials in the query string. There are no native tournament screens.
   - State 2 opens `status.jsp?eid=&name2=&password2=` (`:2268-2283`).
   - State 1 opens `tournamentConfirm.jsp?eid=&...` (`:2285-2302`). This is the sign-up confirmation page.
   - Any other state opens `statusRound.jsp?eid=&round=&...` (`:2303-2324`).
   - A `development` flag swaps in `https://localhost/...`.
3. **Game rows tagged "Tournament"** (`:1106`, `:1340`, and `PentePlayer.m:110`). These are games, not tournament listings, so they are out of scope.
4. Nothing else matched in `*.m`, `*.swift`, storyboards or plists. The tournaments URL appears only in those three tap-handler cases, plus their localhost variants.

**Data source and format**
- The request is `GET {host}/gameServer/mobile/json/index.jsp?name=&password=` (`Dashboard/DashboardEndpoint.swift:9-12`), fetched by `DashboardService.swift`.
- `WireDashboard.tournaments: [WireTournament]?` (`DashboardWire.swift:99`) holds name, eventId, numRounds, gameName, status and date.
- `DashboardMapping.swift:146-155` maps these onto the `Tournament` class: name, tournamentID, round, game, tournamentState (from `status`) and date.
- The `Tournament` class (`PentePlayer.h:82-88`) is all strings.
- There is no registered, signed-up or "mine" field anywhere in the wire, the mapping or the class.
- The wire structs are `Decodable`, so extra JSON keys are ignored. A new optional field such as `registered: Bool?` or a small `FlexibleString` would be additive and backward compatible.

**Player identity**
- Identity is the `username` and `password` ivars used in the URLs (`:2272`, `:2291`), and the dashboard request is already authenticated by them. The server knows the player on every dashboard call, so no iOS-side identity work is needed.

**Reusable visual vocabulary**
- The `●` status dot is the existing per-row indicator, colored orange or green (`:1393-1411`). A registered state could be a third color, or a suffix such as "Registered ✓" on the subtitle line (`detailTextLabel`).
- The home screen has no tournament-specific badge. Crown/winner icons (`crown`, `tourneyWinner`; `DashboardMapping.swift:65-139`, `KidAccounts.swift:9-37`) mean "won a tournament" and shouldn't be reused for "registered".
- Reusing crown.jspf on the web would make the meaning inconsistent with iOS.

**Constraints**
- **Dark mode:** cells use `systemBackgroundColor` (`:1366`), but the dot uses fixed `orangeColor` and `greenColor` (`:1393-1411`). A new color or SF Symbol (a system symbol with a tint) should be dynamic (`systemBlueColor`, `labelColor`) or it will look wrong in dark mode.
- **iPhone and iPad:** the label frames are hand-set from `screenWidth` (`:4689-4695`) with a fixed 22 and 18 pt height. A longer subtitle will truncate on iPhone, so keep any registered text short or append it to the existing subtitle. Per `penteLive-iOS/CLAUDE.md`, the layout must work on both device types.
- **Localization:** all strings use `NSLocalizedString`, so a new string needs entries in every `.strings` file.
- **Dashboard scope:** the section only shows what the server includes, so "I'm signed up" appears only if the server lists that tournament.

**Cheapest hook**
- Add a boolean or flag per tournament to the dashboard JSON on the server (the `mobile/json/index.jsp` tournaments array).
- Decode it as an optional in `WireTournament` (`DashboardWire.swift:80`).
- Add a `registered` property to `Tournament` (`PentePlayer.h:82`) and map it in `DashboardMapping.swift:146`.
- Render it in the cell block at `GamesTableViewController.m:1393-1413`.
- Otherwise the app would need a separate call per tournament to learn the player's status, which is much more expensive.

## android

Android audit (read-only, nothing edited). Paths are under `penteLive-Android/app/src/main/java/be/submanifold/pentelive/` unless noted.

**Surfaces**
- The only tournament listing in the app is the dashboard "tournaments" group, `DashboardListAdapter.TOURNAMENTGROUP = 5` (`DashboardListAdapter.java:33`).
  - The count and title come from `playerData.getTournaments().size()` (`:102`, `:198`).
  - Row rendering is at `:324-336`:
    - `mainText = "\u2B24  " + name` (`:326`). `\u2B24` is a black large circle.
    - `detailText` depends on state (`:327-333`): `registration_open_until` for state "1", `registration_closed` for "2", otherwise `tournament_started` with the round.
    - `ratingText = "(" + game + ")"` (`:334`).
  - The `\u2B24` dot is colored at `:403-409`. It is `Color.GREEN` by default, and `R.color.orange` (#ffa500, `res/values/colors.xml:5`) when the state is "1" or "2".
  - `ratingColorText` is hidden for these rows (`:325`).
- Tapping a row (`MainActivity.java:114-134`) opens `WebViewActivity` with a URL chosen by state:
  - State 2 goes to `/gameServer/tournaments/status.jsp?eid=`.
  - State 1 goes to `tournamentConfirm.jsp?eid=`.
  - Any other state goes to `statusRound.jsp?eid=&round=`.
- Nothing in the app links to the `/gameServer/tournaments/` index page (no match in `java` or `res`). There is no native tournament activity and no finished-tournament list.
- The group's collapsed state is stored under `PREFS_TOURNAMENTS_COLLAPSED_KEY` (`PrefUtils.java:18`, `MainActivity.java:302`).

**Data source and whether it carries signed-up info**
- The data comes from `POST /gameServer/mobile/json/index.jsp` (`PentePlayer.java:429` and `:744`).
- It is parsed into `JsonModels.IndexResponse.TournamentEntry` (`JsonModels.java:109-116`). The fields are `name`, `eventId`, `numRounds`, `gameName`, `status` and `date`. There is no registered or signed-up field.
- `PentePlayer.java:367-378` copies each entry into `Tournament` (`Tournament.java`), which has no registration field. It is passed between activities as a Parcelable, with the fields written at `:68-70`.
- The server builds the list in `pente.org/dsg_src/java/org/pente/gameServer/mobile/IndexResponse.java:657-683`. It is not filtered by player.
  - It lists every upcoming tournament, with status 1 and the signup-end date.
  - It then lists every current tournament, with status 2 if `numRounds == 0` and status 3 otherwise, and the start date.
  - The `status` doc comment is at `:243`.
  - The builder holds a `tourneyStorer` and the player data. The player is authenticated from the POST's own name and password (`AuthedHttp.java:147` comment, `PentePlayer.java:741`).
- So registration status is not available on Android today. The player is known on the server in this request, and there is no per-tournament registration lookup in the response.

**Cheapest data hook**
- Server: add a `registered` boolean to `TournamentEntry` in `IndexResponse.java`. The player identity is already in the builder, so this is a one-line lookup per tournament inside `buildTournaments`. The query should reuse whatever `tournamentConfirm.jsp` uses to check an existing registration. I did not check that.
- Android: add `public boolean registered` to `JsonModels.TournamentEntry`, a field on `Tournament` (constructor, Parcel read at `:50-55`, write at `:68-70`), and pass it through at `PentePlayer.java:372`.
- Old app builds ignore the extra JSON field, so server-first deploy is safe. This matches the "deploy server before app releases" pattern in memory.
- Finished tournaments are not on Android at all, and an in-progress tournament's participation is implicit in what the player sees. The hook mainly matters for status 1 (and 2).

**Visual vocabulary to reuse**
- The existing dot is green or orange, set at `DashboardListAdapter.java:403-409`. The cheapest cue is a third state or suffix for registered. Examples are a check mark ("\u2714") in the main text, or a "Registered" string in the detail line. Both would need new strings in `res/values/strings.xml` and `values-de/strings.xml`. The existing registration strings are at `strings.xml:50-51`.
- Crowns come from `tourneyWinner`, which is player-level and unrelated to registration. `NameStyle.java` colors player names. Neither fits a row-level badge.
- Row layout: `res/layout/dashboardrow_layout.xml`.

**Theme and device constraints**
- The app theme is `Theme.AppCompat.DayNight.NoActionBar` (`res/values/styles.xml:4`). `res/values-night/colors.xml` exists, so any new color needs a night override.
- Rows set their own colors in code (`useDarkColor`, `Color.rgb(222,236,222)` highlights), so check contrast of a new cue in both modes.
- There are no tablet or landscape resource folders, only one `layout` directory.
- Any "registered" cue is a text and dot cue inside the existing expandable-list row. No new layout is needed.

**Web caveat**
- State 1 rows open the web page `tournamentConfirm.jsp` in the WebView. If the web page itself shows registration status, the Android cue is only needed on the dashboard row. I did not inspect that JSP.

## react

None of the three React apps show a tournament list or tournament signup. I only checked the three scoped `src` trees, not the Tomcat/JSP side where `/gameServer/tournaments/` lives.

**Grep:** I ran `grep -rniE "tournament|tourney|signup|sign-up"` over each `src` tree, excluding `graphify-out` and `node_modules`.

**react_mmai/src** has no tournament UI.
- The only hits are the rule-engine methods `#applyTournamentRule` and `#undoTournamentRule` in `Classes/GameClass.js` (about lines 590-820, 28 hits in total).
- That is the Pente "tournament rule", a first-player opening restriction, not a tournament event.

**react_pentedb/src** has no tournament UI.
- The hits are all in `game/GameClass.js` (lines 27-609) and `game/__tests__/replayDispatch.test.js:7`.
- They are the same `postRule: 'tournament'` rule-engine hits as in mmai.

**react_live_game_room/src** has no tournament list or signup, but it does have tournament-aware game-room code.
- The first group of hits is the same rule-engine code in `Classes/GameClass.js`, plus the replay test.
- `Classes/UserClass.js:89-94` reads `gameData.tourneyWinner` to pick a crown value (the winner crown icon). It uses `Math.min` when the value is below 4 and `Math.max` otherwise. This is the existing crown vocabulary that the server-rendered `crown.jspf` mirrors, though I didn't read that file.
- `redux_reducers/rootReducer.js:85` sets `tournament: false`, and `:106` sets `s.tournament = p.serverData.tournament`. This is a boolean flag saying the live room itself is a tournament room.
- That flag is only consumed to hide controls in a tournament room:
  - `Components/Table/Seat.js:42` and `:81`.
  - `Components/Table/GameInfoPanel.js:222` and `:267`.
  - `Pages/Room.js:108`.
  - `redux_reducers/utils.js:99`.
- The remaining hits are wire fixtures (`protocol/__fixtures__/wire-fixtures.json`, many `tourneyWinner: 0` entries and `"tournament": false` at line 408) and tests.
- None of this is a browse-tournaments surface, and none of it holds per-player registration status.

**For the feature:** the work is outside these three apps. The `/gameServer/tournaments/` page is server-rendered JSP, so the registration indicator belongs in the backend and the mobile apps.

I didn't map the JSP, Android or iOS surfaces, the data hook, theming, or iPhone/iPad constraints. Those parts of the brief are still open.
