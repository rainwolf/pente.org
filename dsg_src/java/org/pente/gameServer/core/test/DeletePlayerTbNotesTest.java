package org.pente.gameServer.core.test;

import junit.framework.TestCase;

import org.pente.gameServer.client.web.DeletePlayerServlet;
import org.pente.turnBased.TBNote;
import org.pente.turnBased.TBStoreException;
import org.pente.turnBased.test.InMemoryTBNoteStorer;

/**
 * Account deletion removes the player's private TB notes.
 * Lives under core/test because the build's compile-tests excludes client/**.
 *
 * Run: ant test-one -Dtest=org.pente.gameServer.core.test.DeletePlayerTbNotesTest
 */
public class DeletePlayerTbNotesTest extends TestCase {

    public DeletePlayerTbNotesTest(String name) {
        super(name);
    }

    public void testDeletesOnlyThatPlayersNotes() throws Exception {
        InMemoryTBNoteStorer storer = new InMemoryTBNoteStorer();
        storer.insert(new TBNote(10, 1, "a", 5));
        storer.insert(new TBNote(11, 1, "b", 5));
        storer.insert(new TBNote(10, 2, "c", 5));

        assertTrue(DeletePlayerServlet.deleteTbNotes(storer, 1));

        assertNull(storer.load(10, 1));
        assertNull(storer.load(11, 1));
        assertNotNull(storer.load(10, 2));
    }

    public void testNullStorerFails() {
        assertTrue(!DeletePlayerServlet.deleteTbNotes(null, 1));
    }

    public void testStorerErrorFails() {
        InMemoryTBNoteStorer failing = new InMemoryTBNoteStorer() {
            @Override
            public synchronized void deleteAllForPlayer(long pid) throws TBStoreException {
                throw new TBStoreException("boom");
            }
        };
        assertTrue(!DeletePlayerServlet.deleteTbNotes(failing, 1));
    }
}
