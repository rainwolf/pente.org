package org.pente.gameServer.core.test;

import junit.framework.TestCase;

import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.DSGPlayerStorerRegisterHandler;
import org.pente.gameServer.core.RegisterHandler;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.gameServer.kids.test.MapPlayerStorer;

/** Email rules of the check shared by /join, the profile form and kid creation. */
public class RegisterEmailTest extends TestCase {

    /** jakarta.mail sends the low byte of each char: these two become CR and LF (CVE-2025-7962). */
    private static final String WIDE_LINE_END = "a@b.c" + (char) 0x560d + (char) 0x560a + "x";

    private static final String[] REFUSED = {
            WIDE_LINE_END, "a\r\n@b.c", "a@b.c\r", "a@b.c\n", "a b@c.d", "a@b.c ", "a\t@b.c",
            "a" + (char) 0 + "@b.c", "a@b.c" + (char) 0x7f, "a@b.c" + (char) 0x85, "a" + (char) 0xa0 + "@b.c",
            "j" + (char) 0xf6 + "rg@b.c", "a@b" + (char) 0x2028 + ".c", Character.toString(0x1f600) + "@b.c"};

    private MapPlayerStorer players;
    private RegisterHandler handler;

    public RegisterEmailTest(String name) {
        super(name);
    }

    protected void setUp() {
        players = new MapPlayerStorer();
        handler = new DSGPlayerStorerRegisterHandler(players);
    }

    private void store(String email) {
        SimpleDSGPlayerData d = new SimpleDSGPlayerData();
        d.setPlayerID(7);
        d.setName("player1");
        d.setEmail(email);
        players.put(d);
    }

    private boolean valid(String email, boolean updating) {
        return handler.isValidRegistration("player1", "secret1", email, updating);
    }

    private int register(String email) {
        return handler.register("player1", "secret1", "x", email, false, false,
                null, null, DSGPlayerData.UNKNOWN, 0, null);
    }

    public void testUsualAddressesAccepted() {
        store("old@example.com");
        for (String email : new String[]{"a@b.c", "first.last+tag@mail.example.co.uk",
                "o'brien_x-1@example.com", "!#$%&*/=?^{|}~@example.com"}) {
            assertTrue(email, valid(email, false));
            assertTrue(email, valid(email, true));
        }
    }

    public void testUnsafeAddressesRefused() {
        store("old@example.com");
        for (int i = 0; i < REFUSED.length; i++) {
            assertTrue("new " + i, !valid(REFUSED[i], false));
            assertTrue("change " + i, !valid(REFUSED[i], true));
        }
    }

    public void testRegisterReportsInvalidData() throws Exception {
        assertEquals(RegisterHandler.ERROR_INVALID_DATA, register(WIDE_LINE_END));
        assertNull(players.loadPlayer("player1"));
        assertEquals(RegisterHandler.SUCCESS, register("a@b.c"));
    }

    public void testUnchangedStoredAddressStillSaves() {
        for (String email : REFUSED) {
            store(email);
            assertTrue(valid(email, true));
            assertTrue(!valid(email, false));
            assertTrue(!valid("x" + email, true));
        }
    }

    public void testUnsafeAddressRefusedWithoutStoredPlayer() {
        assertTrue(!valid(WIDE_LINE_END, true));
        store(null);
        assertTrue(!valid(WIDE_LINE_END, true));
        store(WIDE_LINE_END);
        players.failLoads = true;
        assertTrue(!valid(WIDE_LINE_END, true));
        assertTrue(valid("a@b.c", true));
    }

    public void testOtherEmailRulesUnchanged() {
        assertTrue(!valid(null, false));
        assertTrue(!valid("nobody", false));
        assertTrue(!valid("a@b", false));
        assertTrue(valid("a".repeat(96) + "@b.c", false));
        assertTrue(!valid("a".repeat(97) + "@b.c", false));
        store("nobody");
        assertTrue(!valid("nobody", true));
    }
}
