package org.pente.gameServer.tourney.test;

import java.util.Arrays;
import java.util.List;

import junit.framework.TestCase;

import org.pente.gameServer.tourney.SignupCheck;

public class SignupCheckTest extends TestCase {

    public SignupCheckTest(String name) {
        super(name);
    }

    public void testRegisteredPidMatches() {
        List<Long> roster = Arrays.asList(5L, 7L);
        assertTrue(SignupCheck.isRegistered(roster, 7L));
        assertTrue(!SignupCheck.isRegistered(roster, 8L));
    }

    public void testZeroPidNeverRegistered() {
        assertTrue(!SignupCheck.isRegistered(Arrays.asList(0L, 7L), 0L));
    }

    public void testNullRosterIsFalse() {
        assertTrue(!SignupCheck.isRegistered(null, 7L));
    }

    public void testUnregisteredIsEmpty() {
        assertEquals("", SignupCheck.webMark(false, true));
        assertEquals("", SignupCheck.webMark(false, false));
    }

    public void testMarkupExact() {
        assertEquals("<span class=\"tsignupcheck\" style=\"color:" + SignupCheck.ORANGE
            + "\" role=\"img\" aria-label=\"Signed up\" title=\"Signed up\">&#x2713;</span> ",
            SignupCheck.webMark(true, false));
    }

    public void testStartedIsGreen() {
        String m = SignupCheck.webMark(true, true);
        assertTrue(m.contains("color:" + SignupCheck.GREEN + "\""));
        assertTrue(!m.contains(SignupCheck.ORANGE));
    }

    public void testColourValues() {
        assertEquals("#FF8000", SignupCheck.ORANGE);
        assertEquals("#2b8a2e", SignupCheck.GREEN);
    }

    public void testNoVisibleText() {
        String visible = SignupCheck.webMark(true, false).replaceAll("<[^>]*>", "").trim();
        assertEquals("&#x2713;", visible);
    }
}
