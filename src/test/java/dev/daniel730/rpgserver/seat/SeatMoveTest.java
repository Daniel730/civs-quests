package dev.daniel730.rpgserver.seat;

import org.junit.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SeatMoveTest {

    @Test
    public void jumpGoesThroughEveryMoveAndBack() {
        Set<SeatMove> seen = EnumSet.noneOf(SeatMove.class);
        SeatMove move = SeatMove.IDLE;
        for (int i = 0; i < SeatMove.values().length; i++) {
            seen.add(move);
            move = move.next();
        }
        assertEquals(EnumSet.allOf(SeatMove.class), seen);
        assertEquals(SeatMove.IDLE, move);
    }

    @Test
    public void namesWorkWithOrWithoutCedilla() {
        assertEquals(Optional.of(SeatMove.DANCE), SeatMove.byId("dançar"));
        assertEquals(Optional.of(SeatMove.DANCE), SeatMove.byId("DANCAR"));
        assertEquals(Optional.empty(), SeatMove.byId("voar"));
    }

    @Test
    public void headNeverJumpsBetweenSteps() {
        for (SeatMove move : SeatMove.values()) {
            for (int t = 0; t < move.length(); t += SeatMove.STEP) {
                SeatMove.Frame a = move.frame(t);
                SeatMove.Frame b = move.frame(t + SeatMove.STEP);
                assertTrue(move + " yaw at " + t, Math.abs(a.yaw() - b.yaw()) <= 25);
                assertTrue(move + " pitch at " + t, Math.abs(a.pitch() - b.pitch()) <= 25);
                assertTrue(move + " pitch at " + t, Math.abs(a.pitch()) <= 90);
                assertTrue(move + " lift at " + t, a.lift() >= 0 && a.lift() <= 0.2);
            }
        }
    }

    @Test
    public void everyMoveDoesWhatItsNameSays() {
        assertEquals(EnumSet.of(SeatMove.Cue.NONE), cues(SeatMove.IDLE));
        assertEquals(EnumSet.of(SeatMove.Cue.NONE, SeatMove.Cue.NOTE), cues(SeatMove.DANCE));
        assertEquals(EnumSet.of(SeatMove.Cue.NONE, SeatMove.Cue.BITE), cues(SeatMove.EAT));
        assertEquals(EnumSet.of(SeatMove.Cue.NONE, SeatMove.Cue.GULP), cues(SeatMove.DRINK));
        assertTrue(cues(SeatMove.TOAST).containsAll(EnumSet.of(SeatMove.Cue.CLINK, SeatMove.Cue.GULP)));
    }

    @Test
    public void clockCanStartAnywhere() {
        assertEquals(SeatMove.DRINK.frame(44), SeatMove.DRINK.frame(44 + 80 * 1000L));
        assertEquals(SeatMove.DRINK.frame(44), SeatMove.DRINK.frame(45));
    }

    @Test
    public void anglesFitTheByteOfTheProtocol() {
        assertEquals(0, SeatPackets.angle(0));
        assertEquals(64, SeatPackets.angle(90));
        assertEquals(-64, SeatPackets.angle(270));
        assertEquals(-64, SeatPackets.angle(-90));
    }

    @Test
    public void ownArmsGoUpAndDownInEveryMoveButIdle() {
        for (SeatMove move : SeatMove.values()) {
            Set<Boolean> raised = new HashSet<>();
            for (int t = 0; t < move.length(); t += SeatMove.STEP) {
                raised.add(move.frame(t).raised());
            }
            assertEquals(move.toString(), move == SeatMove.IDLE ? 1 : 2, raised.size());
        }
    }

    private static Set<SeatMove.Cue> cues(SeatMove move) {
        Set<SeatMove.Cue> cues = EnumSet.noneOf(SeatMove.Cue.class);
        for (int t = 0; t < move.length(); t += SeatMove.STEP) {
            cues.add(move.frame(t).cue());
        }
        return cues;
    }
}
