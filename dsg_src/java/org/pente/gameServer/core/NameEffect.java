package org.pente.gameServer.core;

/**
 * Animated player names. A player whose subscription carries
 * {@link MySQLDSGPlayerStorer#NAMEEFFECTS} picks one; the choice is stored in
 * {@code dsg_player.name_effect} and survives a lapsed subscription. Clients only
 * ever draw {@link #shown}, so the rule lives here and nowhere else.
 */
public final class NameEffect {

    /** shown: plain name. As a stored choice: nothing picked yet, which shows {@link #GLEAM}. */
    public static final int NONE = 0;
    public static final int GLEAM = 1;
    public static final int COMET = 2;
    public static final int FIVE = 3;
    public static final int DROP = 4;
    public static final int SPARKLE = 5;
    public static final int WAVE = 6;
    /** stored choice only: the player wants a plain name */
    public static final int OFF = 7;

    /** labels for the settings page, by effect */
    private static final String[] LABELS = {"", "Gleam", "Comet", "Five in a row", "Stone drop", "Sparkle",
            "Colour wave", "No effect"};

    private NameEffect() {
    }

    public static String label(int choice) {
        return LABELS[choice];
    }

    /** a choice a player may save */
    public static boolean isChoice(int choice) {
        return choice >= GLEAM && choice <= OFF;
    }

    public static boolean isAllowed(int subscriberLevel) {
        return (subscriberLevel & MySQLDSGPlayerStorer.NAMEEFFECTS) != 0;
    }

    /** The effect to draw, {@link #NONE} to {@link #WAVE}. */
    public static int shown(int choice, int subscriberLevel) {
        if (!isAllowed(subscriberLevel) || choice == OFF) {
            return NONE;
        }
        return isChoice(choice) ? choice : GLEAM;
    }

    /** The saved form value, or -1 when it is not a valid choice. */
    public static int parseChoice(String value) {
        try {
            int choice = Integer.parseInt(value.trim());
            return isChoice(choice) ? choice : -1;
        } catch (RuntimeException e) {
            return -1;
        }
    }
}
