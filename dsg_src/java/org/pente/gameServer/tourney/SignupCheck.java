package org.pente.gameServer.tourney;

import java.util.List;

/**
 * Signed-up checkmark helpers for tournament pages.
 */
public final class SignupCheck {

    /** iOS UIColor.orangeColor. */
    public static final String ORANGE = "#FF8000";
    /** Darker web green (app #00FF00 is illegible on white). */
    public static final String GREEN = "#2b8a2e";

    private SignupCheck() {}

    /** True when pid > 0 and the roster contains it. Null roster is false. */
    public static boolean isRegistered(List<Long> rosterPids, long pid) {
        return pid > 0 && rosterPids != null && rosterPids.contains(pid);
    }

    /** "" when not registered; otherwise the checkmark span.
     *  started == true means in progress with rounds > 0 (green); otherwise orange. */
    public static String webMark(boolean registered, boolean started) {
        if (!registered) {
            return "";
        }
        return "<span class=\"tsignupcheck\" style=\"color:" + (started ? GREEN : ORANGE)
            + "\" role=\"img\" aria-label=\"Signed up\" title=\"Signed up\">&#x2713;</span> ";
    }
}
