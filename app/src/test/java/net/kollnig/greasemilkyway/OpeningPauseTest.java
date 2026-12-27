package net.kollnig.greasemilkyway;

import static org.junit.Assert.*;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class OpeningPauseTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final OpeningPause pause = new OpeningPause(context);

    @Test public void choicesPersistAndRemainIndependentOfBlocking() {
        assertTrue(pause.selected().isEmpty());
        pause.select("a", true);
        assertTrue(new OpeningPause(context).selected().contains("a"));
        assertTrue(new ServiceConfig(context).isPackageDisabled("a"));
        pause.select("a", false);
        assertTrue(pause.selected().isEmpty());
    }

    @Test public void countdownNeedsAnExplicitStartAndGrantsOnlyOneAppTenMinutes() {
        pause.select("a", true);
        pause.select("b", true);
        assertTrue(pause.enter("a", 0));
        assertFalse(pause.enter("a", 1));
        assertFalse(pause.complete(9000));
        pause.start(10000);
        pause.start(12000);
        assertFalse(pause.complete(14999));
        assertTrue(pause.complete(15000));
        assertFalse(pause.complete(15001));
        assertFalse(pause.enter("a", 700000));
        pause.leave();
        assertFalse(pause.enter("a", 614999));
        assertTrue(pause.enter("b", 614999));
        assertTrue(pause.enter("a", 615000));
        assertEquals(1, new OpeningPause(context).completed());
    }

    @Test public void adoptionDepartureAndNotNowNeverGrantEntry() {
        pause.select("a", true);
        pause.adopt("a");
        assertFalse(pause.enter("a", 0));
        pause.leave();
        assertTrue(pause.enter("a", 1));
        pause.shown();
        pause.start(2);
        pause.leave();
        assertFalse(pause.complete(6000));
        assertTrue(pause.enter("a", 6001));
        pause.shown();
        pause.start(6002);
        pause.decline();
        assertFalse(pause.complete(12000));
        assertEquals(2, pause.prompts());
        assertEquals(1, pause.declined());
        assertEquals(0, pause.completed());
        pause.leave();
        assertTrue(pause.enter("a", 12001));
    }
}
