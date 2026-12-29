package org.pente.gameServer.core.test;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import junit.framework.TestCase;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.MySQLDSGPlayerStorer;
import org.pente.gameServer.core.NameEffect;
import org.pente.gameServer.core.SimpleDSGPlayerData;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/** Who shows an animated name, and that live clients and the Redis cache get the same answer. */
public class NameEffectTest extends TestCase {

    private static final int YEAR = MySQLDSGPlayerStorer.ONEYEAR | MySQLDSGPlayerStorer.DBACCESS;
    private static final int YEAR_WITH_EFFECTS = YEAR | MySQLDSGPlayerStorer.NAMEEFFECTS;

    public NameEffectTest(String name) {
        super(name);
    }

    public void testOrdinarySubscriberShowsNothingWhateverTheChoice() {
        for (int choice = 0; choice <= NameEffect.OFF; choice++) {
            assertEquals(NameEffect.NONE, NameEffect.shown(choice, YEAR));
            assertEquals(NameEffect.NONE, NameEffect.shown(choice, 0));
        }
    }

    public void testSupporterShowsTheChoiceAndGleamByDefault() {
        assertEquals(NameEffect.GLEAM, NameEffect.shown(0, YEAR_WITH_EFFECTS));
        for (int choice = NameEffect.GLEAM; choice <= NameEffect.WAVE; choice++) {
            assertEquals(choice, NameEffect.shown(choice, YEAR_WITH_EFFECTS));
        }
        assertEquals(NameEffect.NONE, NameEffect.shown(NameEffect.OFF, YEAR_WITH_EFFECTS));
        assertEquals(NameEffect.GLEAM, NameEffect.shown(200, YEAR_WITH_EFFECTS));
    }

    public void testFlagIsNotUsedByAnExistingLevel() {
        int others = MySQLDSGPlayerStorer.NOADS | MySQLDSGPlayerStorer.UNLIMITEDTBGAMES | MySQLDSGPlayerStorer.DBACCESS
                | MySQLDSGPlayerStorer.UNLIMITEDMOBILETBGAMES | MySQLDSGPlayerStorer.ONEMONTH | MySQLDSGPlayerStorer.ONEYEAR;
        assertEquals(0, others & MySQLDSGPlayerStorer.NAMEEFFECTS);
    }

    public void testParseChoice() {
        assertEquals(NameEffect.COMET, NameEffect.parseChoice("2"));
        assertEquals(NameEffect.OFF, NameEffect.parseChoice(" 7 "));
        for (String bad : new String[]{null, "", "0", "8", "-1", "comet"}) {
            assertEquals(-1, NameEffect.parseChoice(bad));
        }
    }

    public void testPlayerFollowsLevelAndChoiceInEitherOrder() {
        DSGPlayerData d = new SimpleDSGPlayerData();
        d.setNameEffectChoice(NameEffect.COMET);
        assertEquals(NameEffect.NONE, d.getNameEffect());
        d.setSubscriberLevel(YEAR_WITH_EFFECTS);
        assertEquals(NameEffect.COMET, d.getNameEffect());
        d.setNameEffectChoice(NameEffect.WAVE);
        assertEquals(NameEffect.WAVE, d.getNameEffect());
        d.setSubscriberLevel(YEAR);
        assertEquals(NameEffect.NONE, d.getNameEffect());
        assertEquals("the choice survives a lapsed subscription", NameEffect.WAVE, d.getNameEffectChoice());
    }

    public void testLiveWireAndCacheCarryTheShownEffect() throws Exception {
        SimpleDSGPlayerData d = new SimpleDSGPlayerData();
        d.setSubscriberLevel(YEAR_WITH_EFFECTS);
        d.setNameEffectChoice(NameEffect.FIVE);
        // Color needs JVM options to be reflected on, and is not what this checks
        Gson gson = new GsonBuilder().registerTypeAdapter(Color.class,
                (JsonSerializer<Color>) (color, type, context) -> new JsonPrimitive(color.getRGB())).create();
        JsonObject json = gson.toJsonTree(d).getAsJsonObject();
        assertEquals(NameEffect.FIVE, json.get("nameEffect").getAsInt());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ObjectOutputStream out = new ObjectOutputStream(bytes);
        out.writeObject(d);
        out.close();
        DSGPlayerData cached = (DSGPlayerData) new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray())).readObject();
        assertEquals(NameEffect.FIVE, cached.getNameEffect());
        assertEquals(NameEffect.FIVE, cached.getNameEffectChoice());
    }
}
