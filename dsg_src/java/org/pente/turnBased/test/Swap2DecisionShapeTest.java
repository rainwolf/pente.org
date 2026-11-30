package org.pente.turnBased.test;

import java.util.function.IntPredicate;

import junit.framework.*;
import org.pente.turnBased.Swap2DecisionShape;

public class Swap2DecisionShapeTest extends TestCase {

    // opening stones already on the board (centre 180 + neighbours)
    private static final IntPredicate OCC3 = p -> p == 180 || p == 181 || p == 200;
    private static final IntPredicate OCC5 = p -> p == 180 || p == 181 || p == 200 || p == 220 || p == 240;

    public static void main(String[] args) {
        junit.textui.TestRunner.main(new String[]{Swap2DecisionShapeTest.class.getName()});
    }

    public static Test suite() {
        return new TestSuite(Swap2DecisionShapeTest.class);
    }

    public Swap2DecisionShapeTest(String name) {
        super(name);
    }

    private static String v(int numMoves, IntPredicate occ, int... moves) {
        return Swap2DecisionShape.validate(moves, numMoves, occ);
    }

    // --- valid shapes, numMoves 3 ---
    public void testValid3PlayAsWhite() { assertNull(v(3, OCC3, 0)); }
    public void testValid3PlayAsBlackWithStone() { assertNull(v(3, OCC3, 1, 100)); }
    public void testValid3PassTwoStones() { assertNull(v(3, OCC3, 2, 100, 101)); }
    public void testValid3BoardEdges() { assertNull(v(3, OCC3, 2, 0, 360)); }

    // --- valid shapes, numMoves 5 ---
    public void testValid5PlayAsWhite() { assertNull(v(5, OCC5, 0)); }
    public void testValid5PlayAsBlackWithStone() { assertNull(v(5, OCC5, 1, 100)); }

    // --- missing stones ---
    public void testEmpty() { assertNotNull(v(3, OCC3)); }
    public void testNull() { assertNotNull(Swap2DecisionShape.validate(null, 3, OCC3)); }
    public void testMissingStone3() { assertNotNull(v(3, OCC3, 1)); }
    public void testMissingStone5() { assertNotNull(v(5, OCC5, 1)); }
    public void testPassNoStones() { assertNotNull(v(3, OCC3, 2)); }
    public void testPassOneStone() { assertNotNull(v(3, OCC3, 2, 100)); }

    // --- extra values ---
    public void testExtraAfterZero3() { assertNotNull(v(3, OCC3, 0, 100)); }
    public void testExtraAfterZero5() { assertNotNull(v(5, OCC5, 0, 100)); }
    public void testExtraAfterOne() { assertNotNull(v(3, OCC3, 1, 100, 101)); }
    public void testExtraAfterPass() { assertNotNull(v(3, OCC3, 2, 100, 101, 102)); }

    // --- unknown codes ---
    public void testUnknownCode() { assertNotNull(v(3, OCC3, 7)); }
    public void testNegativeCode() { assertNotNull(v(3, OCC3, -1)); }
    public void testPassCodeAt5() { assertNotNull(v(5, OCC5, 2, 100, 101)); }
    public void testBadNumMoves() { assertNotNull(v(4, OCC3, 0)); }

    // --- out of range ---
    public void testStoneNegative() { assertNotNull(v(3, OCC3, 1, -1)); }
    public void testStoneTooHigh() { assertNotNull(v(5, OCC5, 1, 361)); }
    public void testPassStoneOutOfRange() { assertNotNull(v(3, OCC3, 2, 100, 361)); }
    public void testPassStoneNegative() { assertNotNull(v(3, OCC3, 2, -5, 100)); }

    // --- duplicate pass stones ---
    public void testDuplicatePassStones() { assertNotNull(v(3, OCC3, 2, 100, 100)); }

    // --- occupied points ---
    public void testOneOnOccupied3() { assertNotNull(v(3, OCC3, 1, 180)); }
    public void testOneOnOccupied5() { assertNotNull(v(5, OCC5, 1, 240)); }
    public void testPassFirstOnOccupied() { assertNotNull(v(3, OCC3, 2, 181, 100)); }
    public void testPassSecondOnOccupied() { assertNotNull(v(3, OCC3, 2, 100, 200)); }

    // the occupancy predicate MoveServlet builds from the replayed swap2 board
    public void testReplayedBoardOccupancy() {
        org.pente.turnBased.TBGame g = new org.pente.turnBased.TBGame();
        g.setGame(org.pente.game.GridStateFactory.TB_SWAP2PENTE);
        g.addMove(180);
        g.addMove(181);
        g.addMove(200);
        org.pente.game.GridState board = org.pente.game.GridStateFactory.createGridState(g.getGame(), g);
        IntPredicate occ = p -> board.getPosition(p) != 0;
        assertNotNull(Swap2DecisionShape.validate(new int[]{1, 181}, 3, occ));
        assertNull(Swap2DecisionShape.validate(new int[]{1, 100}, 3, occ));
        assertNull(Swap2DecisionShape.validate(new int[]{2, 100, 101}, 3, occ));
    }
}
