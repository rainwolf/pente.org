package org.pente.gameServer.mobile.test;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import junit.framework.*;
import org.pente.game.GridStateFactory;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.gameServer.mobile.IndexResponse;
import org.pente.gameServer.tourney.Tourney;
import org.pente.gameServer.tourney.TourneyRound;
import org.pente.gameServer.tourney.test.InMemoryTourneyStorer;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Checks the per-requesting-player "registered" flag on dashboard tournament entries.
 * Drives the private Builder.buildTournaments reflectively with an in-memory storer.
 */
public class IndexResponseTournamentRegisteredTest extends TestCase {

    public static void main(String[] args) {
        junit.textui.TestRunner.main(new String[]{IndexResponseTournamentRegisteredTest.class.getName()});
    }

    public static Test suite() {
        return new TestSuite(IndexResponseTournamentRegisteredTest.class);
    }

    public IndexResponseTournamentRegisteredTest(String name) {
        super(name);
    }

    private List<IndexResponse.TournamentEntry> entries;

    private static Tourney make(InMemoryTourneyStorer storer, int eid, String name, boolean withRound)
            throws Throwable {
        Tourney t = new Tourney(eid);
        t.setEventID(eid);
        t.setName(name);
        t.setGame(GridStateFactory.TB_PENTE);
        t.setSignupEndDate(new Date());
        t.setStartDate(new Date());
        if (withRound) {
            t.addRound(new TourneyRound(1));
        }
        storer.insertTourney(t);
        return t;
    }

    protected void setUp() throws Exception {
        try {
            init();
        } catch (Exception e) {
            throw e;
        } catch (Throwable t) {
            throw new Exception(t);
        }
    }

    @SuppressWarnings("unchecked")
    private void init() throws Throwable {
        InMemoryTourneyStorer storer = new InMemoryTourneyStorer();
        SimpleDSGPlayerData p = new SimpleDSGPlayerData();
        p.setPlayerID(7L);

        make(storer, 101, "Up In", false);
        storer.addPlayerToTourney(7L, 101);
        make(storer, 102, "Up Out", false);
        storer.addPlayerToTourney(9L, 102);
        make(storer, 201, "Cur In", true);
        storer.addPlayerToTourney(7L, 201);
        make(storer, 202, "Cur Out", false);

        List<Tourney> upcoming = new ArrayList<Tourney>();
        upcoming.add(new Tourney(101));
        upcoming.add(new Tourney(102));
        List<Tourney> current = new ArrayList<Tourney>();
        current.add(new Tourney(201));
        current.add(new Tourney(202));

        IndexResponse.Builder b = new IndexResponse.Builder(p, "tester", null, null, storer, current)
                .setUpcomingTournies(upcoming);
        Method m = IndexResponse.Builder.class.getDeclaredMethod("buildTournaments", DateFormat.class);
        m.setAccessible(true);
        try {
            entries = (List<IndexResponse.TournamentEntry>) m.invoke(b, new SimpleDateFormat("MM/dd/yyyy"));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static JsonObject serialize(Object entry) {
        return new JsonParser().parse(new Gson().toJson(entry)).getAsJsonObject();
    }

    public void testRegisteredFlags() throws Exception {
        assertEquals(4, entries.size());
        boolean[] expected = {true, false, true, false};
        for (int i = 0; i < 4; i++) {
            IndexResponse.TournamentEntry e = entries.get(i);
            assertEquals("entry " + i, expected[i],
                    IndexResponse.TournamentEntry.class.getField("registered").getBoolean(e));
        }
    }

    public void testJsonCarriesRegistered() {
        JsonObject in = serialize(entries.get(0));
        assertTrue(in.has("registered"));
        assertTrue(in.get("registered").getAsBoolean());
        JsonObject out = serialize(entries.get(1));
        assertTrue(out.has("registered"));
        assertTrue(!out.get("registered").getAsBoolean());
    }

    public void testExistingFieldsUnchanged() {
        JsonObject cur = serialize(entries.get(2));
        assertEquals(3, cur.get("status").getAsInt());
        assertEquals(1, cur.get("numRounds").getAsInt());
        assertEquals(201L, cur.get("eventId").getAsLong());
        assertEquals("Cur In", cur.get("name").getAsString());
        assertTrue(cur.get("gameName").getAsString().startsWith("tb-"));
        assertEquals(2, serialize(entries.get(3)).get("status").getAsInt());
        assertEquals(1, serialize(entries.get(0)).get("status").getAsInt());
    }
}
