package org.pente.turnBased.web.test;

// Run: ant test-one -Dtest=org.pente.turnBased.web.test.NoteServletTest

import java.util.Date;

import junit.framework.TestCase;

import org.pente.game.GridStateFactory;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.turnBased.TBGame;
import org.pente.turnBased.TBNote;
import org.pente.turnBased.TBSet;
import org.pente.turnBased.TBStoreException;
import org.pente.turnBased.test.InMemoryTBGameStorer;
import org.pente.turnBased.test.InMemoryTBNoteStorer;
import org.pente.turnBased.web.NoteServlet;

/** Rules of /gameServer/tb/note: seat, subscription, length, stale writes. */
public class NoteServletTest extends TestCase {

    private static final long P1 = 11;
    private static final long P2 = 22;
    private static final long STRANGER = 33;
    private static final long NOW = 1_000_000L;

    private InMemoryTBGameStorer games;
    private InMemoryTBNoteStorer notes;
    private long gid;
    private String gidS;

    public NoteServletTest(String name) {
        super(name);
    }

    public static void main(String[] args) {
        junit.textui.TestRunner.main(new String[]{
                NoteServletTest.class.getName()});
    }

    protected void setUp() throws Exception {
        super.setUp();
        games = new InMemoryTBGameStorer();
        notes = new InMemoryTBNoteStorer();
        gid = createGame(P1, P2);
        gidS = String.valueOf(gid);
    }

    private long createGame(long p1, long p2) throws Exception {
        TBGame g = new TBGame();
        g.setGame(GridStateFactory.TB_PENTE);
        g.setState(TBGame.STATE_ACTIVE);
        g.setPlayer1Pid(p1);
        g.setPlayer2Pid(p2);
        g.setDaysPerMove(3);
        g.setLastMoveDate(new Date());

        TBSet set = new TBSet(101L, g, null);
        set.setPlayer1Pid(p1);
        set.setPlayer2Pid(p2);
        games.createSet(set);
        return set.getGame1().getGid();
    }

    private static DSGPlayerData player(long pid, int level) {
        SimpleDSGPlayerData d = new SimpleDSGPlayerData();
        d.setPlayerID(pid);
        d.setName("p" + pid);
        d.setSubscriberLevel(level);
        return d;
    }

    private static DSGPlayerData sub(long pid) {
        return player(pid, 1);
    }

    private static DSGPlayerData free(long pid) {
        return player(pid, 0);
    }

    private NoteServlet.Reply get(DSGPlayerData me) throws TBStoreException {
        return NoteServlet.handleGet(gidS, me, games, notes);
    }

    private NoteServlet.Reply post(DSGPlayerData me, String note,
                                   String updated, long now) throws TBStoreException {
        return NoteServlet.handlePost(gidS, note, updated, me, games, notes, now);
    }

    private static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    private static void assertError(NoteServlet.Reply r, int status, String error) {
        assertEquals(status, r.status);
        assertEquals(error, r.body.get("error"));
        assertEquals(1, r.body.size());
    }

    public void testParseGid() {
        assertEquals(42, NoteServlet.parseGid("42"));
        assertEquals(42, NoteServlet.parseGid(" 42 "));
        assertEquals(-1, NoteServlet.parseGid(null));
        assertEquals(-1, NoteServlet.parseGid(""));
        assertEquals(-1, NoteServlet.parseGid("abc"));
        assertEquals(-1, NoteServlet.parseGid("0"));
        assertEquals(-1, NoteServlet.parseGid("-5"));
        assertEquals(-1, NoteServlet.parseGid("99999999999999999999"));
    }

    public void testGetErrors() throws Exception {
        NoteServlet.Reply r = NoteServlet.handleGet("abc", sub(P1), games, notes);
        assertError(r, 400, "bad_request");
        assertEquals("{error=bad_request}", r.body.toString());
        assertError(NoteServlet.handleGet("987654", sub(P1), games, notes), 404, "not_found");
        assertError(get(sub(STRANGER)), 403, "not_player");
        assertError(get(null), 403, "not_player");
    }

    public void testGetEmptyForSeatedNonSubscriber() throws Exception {
        NoteServlet.Reply r = get(free(P2));
        assertEquals(200, r.status);
        assertEquals("{\"note\":\"\",\"canEdit\":false,\"updated\":null}",
                NoteServlet.toJson(r.body));
    }

    public void testSaveNewNote() throws Exception {
        NoteServlet.Reply r = post(sub(P1), "plan: block left", "", NOW);
        assertEquals(200, r.status);
        assertEquals("plan: block left", r.body.get("note"));
        assertEquals(Boolean.TRUE, r.body.get("canEdit"));
        assertEquals(Long.valueOf(NOW), r.body.get("updated"));
    }

    public void testOpponentSeesOnlyOwnNote() throws Exception {
        assertEquals(200, post(sub(P1), "p1 secret", "", NOW).status);
        NoteServlet.Reply r = get(sub(P2));
        assertEquals(200, r.status);
        assertEquals("", r.body.get("note"));
        assertNull(r.body.get("updated"));
        assertEquals(200, post(sub(P2), "p2 plan", "", NOW).status);
        assertEquals("p1 secret", get(sub(P1)).body.get("note"));
        assertEquals(2, notes.size());
    }

    public void testUpdateBumpsUpdated() throws Exception {
        post(sub(P1), "one", "", NOW);
        NoteServlet.Reply r = post(sub(P1), "two", String.valueOf(NOW), NOW);
        assertEquals(200, r.status);
        assertEquals(Long.valueOf(NOW + 1), r.body.get("updated"));
        r = post(sub(P1), "three", String.valueOf(NOW + 1), NOW + 500);
        assertEquals(200, r.status);
        assertEquals(Long.valueOf(NOW + 500), r.body.get("updated"));
    }

    public void testStaleIs409() throws Exception {
        post(sub(P1), "stored", "", NOW);

        NoteServlet.Reply r = post(sub(P1), "x", "", NOW + 1);
        assertEquals(409, r.status);
        assertEquals("conflict", r.body.get("error"));
        assertEquals("stored", r.body.get("note"));
        assertEquals(Boolean.TRUE, r.body.get("canEdit"));
        assertEquals(Long.valueOf(NOW), r.body.get("updated"));
        assertEquals("stored", notes.load(gid, P1).getNote());

        assertEquals(409, post(sub(P1), "x", "123", NOW + 1).status);
        assertEquals(409, post(sub(P1), "x", "abc", NOW + 1).status);
        assertEquals("stored", notes.load(gid, P1).getNote());

        assertTrue(notes.delete(gid, P1, NOW));
        r = post(sub(P1), "x", String.valueOf(NOW), NOW + 1);
        assertEquals(409, r.status);
        assertEquals("conflict", r.body.get("error"));
        assertEquals("", r.body.get("note"));
        assertNull(r.body.get("updated"));
        assertTrue(r.body.containsKey("updated"));
        assertEquals(0, notes.size());
    }

    public void testEmptyNoteDeletes() throws Exception {
        post(sub(P1), "stored", "", NOW);
        NoteServlet.Reply r = post(sub(P1), "", String.valueOf(NOW), NOW + 1);
        assertEquals(200, r.status);
        assertEquals("{\"note\":\"\",\"canEdit\":true,\"updated\":null}",
                NoteServlet.toJson(r.body));
        assertEquals(0, notes.size());

        r = post(sub(P1), "", "", NOW + 2);
        assertEquals(200, r.status);
        assertEquals("{\"note\":\"\",\"canEdit\":true,\"updated\":null}",
                NoteServlet.toJson(r.body));
        assertEquals(0, notes.size());
    }

    public void testLengthLimit() throws Exception {
        NoteServlet.Reply r = post(sub(P1), repeat("a", 2000), "", NOW);
        assertEquals(200, r.status);
        assertEquals(repeat("a", 2000), notes.load(gid, P1).getNote());

        r = post(sub(P2), repeat("a", 2001), "", NOW);
        assertError(r, 400, "too_long");
        assertNull(notes.load(gid, P2));

        String emoji = repeat("😀", 1000);
        assertEquals(2000, emoji.length());
        r = post(sub(P2), emoji, "", NOW);
        assertEquals(200, r.status);
        assertEquals(emoji, notes.load(gid, P2).getNote());
    }

    public void testMissingNoteParamIsBadRequest() throws Exception {
        post(sub(P1), "keep me", "", NOW);
        assertError(post(sub(P1), null, String.valueOf(NOW), NOW + 1),
                400, "bad_request");
        assertEquals("keep me", notes.load(gid, P1).getNote());
    }

    public void testNonSubscriberPostIs403() throws Exception {
        assertError(post(free(P2), "hello", "", NOW), 403, "subscribers_only");
        assertEquals(0, notes.size());
    }

    public void testLapsedReadsButCannotWrite() throws Exception {
        post(sub(P1), "old plan", "", NOW);

        NoteServlet.Reply r = get(free(P1));
        assertEquals(200, r.status);
        assertEquals("old plan", r.body.get("note"));
        assertEquals(Boolean.FALSE, r.body.get("canEdit"));
        assertEquals(Long.valueOf(NOW), r.body.get("updated"));

        assertError(post(free(P1), "new", String.valueOf(NOW), NOW + 1),
                403, "subscribers_only");
        assertError(post(free(P1), "", String.valueOf(NOW), NOW + 1),
                403, "subscribers_only");
        assertEquals("old plan", notes.load(gid, P1).getNote());
        assertEquals(NOW, notes.load(gid, P1).getUpdated());
    }

    public void testCheckOrder() throws Exception {
        String big = repeat("a", 3000);
        assertError(post(free(STRANGER), big, "", NOW), 403, "not_player");
        assertError(post(free(P1), big, "", NOW), 403, "subscribers_only");
        post(sub(P1), "stored", "", NOW);
        assertError(post(sub(P1), big, "123", NOW + 1), 400, "too_long");
        assertError(NoteServlet.handlePost("abc", "x", "", sub(P1), games, notes, NOW),
                400, "bad_request");
        assertError(NoteServlet.handlePost("987654", "x", "", sub(P1), games, notes, NOW),
                404, "not_found");
        assertEquals("stored", notes.load(gid, P1).getNote());
    }

    public void testRaceBetweenLoadAndWriteIs409() throws Exception {
        notes = new InMemoryTBNoteStorer() {
            @Override
            public synchronized boolean update(TBNote note, long expectedUpdated)
                    throws TBStoreException {
                super.update(new TBNote(note.getGid(), P1, "other device", NOW + 7),
                        expectedUpdated);
                return super.update(note, expectedUpdated);
            }
        };
        assertEquals(200, post(sub(P1), "first", "", NOW).status);

        NoteServlet.Reply r = post(sub(P1), "mine", String.valueOf(NOW), NOW + 1);
        assertEquals(409, r.status);
        assertEquals("conflict", r.body.get("error"));
        assertEquals("other device", r.body.get("note"));
        assertEquals(Long.valueOf(NOW + 7), r.body.get("updated"));
        assertEquals("other device", notes.load(gid, P1).getNote());
    }

    public void testRawTextRoundTrip() throws Exception {
        String raw = "<script>alert(1)</script> & 😀\nline2";
        assertEquals(200, post(sub(P1), raw, "", NOW).status);
        NoteServlet.Reply r = get(sub(P1));
        assertEquals(raw, r.body.get("note"));
        String json = NoteServlet.toJson(r.body);
        assertTrue(json, json.indexOf("&lt;") < 0);
    }

    public void testFinishedGameStillReadable() throws Exception {
        TBGame g = games.loadGame(gid);
        g.setState(TBGame.STATE_COMPLETED);
        games.updateGameAfterMove(g);
        assertEquals(TBGame.STATE_COMPLETED, games.loadGame(gid).getState());

        assertEquals(200, get(free(P1)).status);
        assertEquals(200, post(sub(P1), "post-mortem", "", NOW).status);
        assertEquals("post-mortem", get(sub(P1)).body.get("note"));
    }
}
