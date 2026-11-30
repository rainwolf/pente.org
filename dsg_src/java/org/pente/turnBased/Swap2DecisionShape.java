package org.pente.turnBased;

import java.util.function.IntPredicate;

/**
 * Request-shape check for the swap2 turn-based decision (DPENTE_STATE_DECIDE
 * at numMoves 3 or 5). Valid shapes, as sent by the web, Android and iOS clients:
 * numMoves 3: [0] | [1, stone] | [2, stone, stone]; numMoves 5: [0] | [1, stone].
 */
public final class Swap2DecisionShape {

    private Swap2DecisionShape() {
    }

    /** @return null when OK, otherwise an error message */
    public static String validate(int[] moves, int numMoves, IntPredicate occupied) {
        if (numMoves != 3 && numMoves != 5) {
            return "Invalid swap2 decision.";
        }
        if (moves == null || moves.length == 0) {
            return "Invalid swap2 decision.";
        }
        int code = moves[0];
        int stones;
        if (code == 0) {
            stones = 0;
        } else if (code == 1) {
            stones = 1;
        } else if (code == 2 && numMoves == 3) {
            stones = 2;
        } else {
            return "Invalid swap2 decision.";
        }
        if (moves.length != 1 + stones) {
            return "Invalid swap2 decision: expected " + stones + " stone(s).";
        }
        for (int i = 1; i < moves.length; i++) {
            if (moves[i] < 0 || moves[i] > 360) {
                return "Invalid swap2 decision: stone off the board.";
            }
            if (occupied.test(moves[i])) {
                return "Invalid swap2 decision: point already occupied.";
            }
        }
        if (stones == 2 && moves[1] == moves[2]) {
            return "Invalid swap2 decision: expected different moves.";
        }
        return null;
    }
}
