package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import jp.otojimaku.core.Interruption.Step;

public class InterruptionTest {
    private static final String FILM = "映画/1200";
    private final Interruption i = new Interruption();
    private double at = 100;

    /** 1.8倍で流れている0.1秒。 */
    private Step play() {
        at += 0.18;
        return i.step(true, false, true, true, at, FILM, 1200, false, false, false);
    }

    private Step stop(boolean loading, boolean sound, boolean aside) {
        return i.step(false, loading, sound, sound, at, FILM, 1200, false, aside, false);
    }

    private void run(int n) {
        for (int k = 0; k < n; k++) assertEquals(Step.RUN, play());
    }

    @Test
    public void stopsAfterASecondAndGoesOnFromTheSamePlace() {
        run(100);
        for (int k = 0; k < 9; k++) assertEquals(Step.WAIT, stop(false, false, false));
        assertEquals(Step.REST, stop(false, false, false));
        run(20);
        assertFalse(i.takeGap());
    }

    @Test
    public void soundOfOtherAppsIsNotUsedWhileResting() {
        run(100);
        for (int k = 0; k < 40; k++) stop(false, k < 2, true);
        for (int k = 0; k < 40; k++) assertEquals(Step.REST, stop(false, true, true));
    }

    @Test
    public void loadingIsNotAnInterruption() {
        run(100);
        for (int k = 0; k < 100; k++) assertEquals(Step.WAIT, stop(true, false, false));
        run(5);
    }

    @Test
    public void returnsToThePlaceWhenTheVideoStartsElsewhere() {
        run(100);
        for (int k = 0; k < 20; k++) stop(false, false, false);
        double place = i.place();
        at = 0; // 動画アプリを開き直して、最初から始まった
        assertEquals(Step.SEEK, play());
        assertEquals(place, i.place(), 0.001);
        assertEquals(Step.WAIT, play());
        at = place;
        for (int k = 0; k < 12; k++) { // 飛んだ直後の、読み込み待ちの無音は使わない
            assertEquals(Step.WAIT, i.step(true, false, k == 0, true, at, FILM, 1200, false, false, false));
        }
        assertFalse(i.takeJoin());
        assertEquals(Step.RUN, play());
        assertTrue(i.takeJoin());
        assertFalse(i.takeJoin());
        run(20);
    }

    /** 続きが長い無音の場面でも、元の場所へ戻そうとしない。 */
    @Test
    public void aLongSilentSceneAfterTheJoinIsNotAJump() {
        run(100);
        for (int k = 0; k < 20; k++) stop(false, false, false);
        for (int k = 0; k < 300; k++) {
            at += 0.18;
            assertEquals(Step.WAIT, i.step(true, false, false, true, at, FILM, 1200, false, false, false));
        }
        run(20);
        assertTrue(i.takeJoin());
    }

    @Test
    public void waitsUntilThePlaceWhenTheAppCannotSeek() {
        run(100);
        for (int k = 0; k < 20; k++) stop(false, false, false);
        double place = i.place();
        at = place - 20;
        assertEquals(Step.SEEK, play());
        i.cannotSeek();
        while (at < place - 0.5) assertEquals(Step.WAIT, play());
        while (at < place) play();
        assertEquals(Step.RUN, play());
        assertFalse(i.takeGap());
    }

    @Test
    public void tellsWhenAPartIsMissing() {
        run(100);
        for (int k = 0; k < 20; k++) stop(false, false, false);
        at += 60;
        assertEquals(Step.SEEK, play());
        i.cannotSeek();
        assertEquals(Step.RUN, play());
        assertTrue(i.takeGap());
        assertFalse(i.takeGap());
        run(50);
    }

    @Test
    public void anotherFilmIsNotMixedIn() {
        run(100);
        for (int k = 0; k < 20; k++) stop(false, false, false);
        for (int k = 0; k < 50; k++) assertEquals(Step.OTHER, i.step(true, false, true, true, k, "別の映画/900", 900, false, false, false));
        run(5);
    }

    @Test
    public void aShorterFilmIsAnotherFilmEvenWithoutAName() {
        run(100);
        for (int k = 0; k < 20; k++) stop(false, false, false);
        assertEquals(Step.OTHER, i.step(true, false, true, true, 3, "", 60, false, false, false));
    }

    @Test
    public void skippingInTheSmallWindowIsPutBack() {
        run(100);
        double place = i.place();
        at += 30;
        Step s = Step.RUN;
        for (int k = 0; k < 10 && s == Step.RUN; k++) s = play();
        assertEquals(Step.SEEK, s);
        assertEquals(place, i.place(), 0.001);
    }

    @Test
    public void theUserMayMoveTheVideoWhileItIsShown() {
        run(100);
        at = 0;
        for (int k = 0; k < 20; k++) {
            at += 0.18;
            assertEquals(Step.RUN, i.step(true, false, true, true, at, FILM, 1200, false, false, true));
        }
        run(20);
    }

    @Test
    public void waitingForRecognitionIsNotAnInterruption() {
        run(100);
        for (int k = 0; k < 600; k++) assertEquals(Step.WAIT, i.step(false, false, false, false, at, FILM, 1200, true, false, false));
        run(5);
    }

    @Test
    public void continuesAfterTheScreenWasLocked() {
        run(100);
        i.cut();
        assertTrue(i.resting());
        assertEquals(Step.REST, stop(false, false, false));
        run(5);
    }

    /** 再生の状態を正しく申告しないアプリでは、今までどおり音だけで決める。 */
    @Test
    public void appsWithoutPlaybackStateAreJudgedBySound() {
        for (int k = 0; k < 200; k++) assertEquals(Step.RUN, i.step(false, false, true, true, Double.NaN, "", 0, false, false, false));
        for (int k = 0; k < 49; k++) assertEquals(Step.WAIT, i.step(false, false, false, false, Double.NaN, "", 0, false, false, false));
        assertEquals(Step.REST, i.step(false, false, false, false, Double.NaN, "", 0, false, true, false));
        assertEquals(Step.REST, i.step(false, false, true, true, Double.NaN, "", 0, false, true, false)); // LINEの音かもしれない
        assertEquals(Step.RUN, i.step(false, false, true, true, Double.NaN, "", 0, false, false, false));
    }

    @Test
    public void filmsAreToldApartOnlyWhenKnown() {
        assertTrue(Interruption.other("A/100", "B/100"));
        assertTrue(Interruption.other("A/100", "A/300"));
        assertFalse(Interruption.other("A/100", "A/101"));
        assertFalse(Interruption.other("A/0", "A/300"));
        assertFalse(Interruption.other("", "A/300"));
        assertFalse(Interruption.other("null/100", "A/100"));
    }

    /** 話が始まって1秒で読み込み待ちになり、その間に小窓になった。再び流れ始めたら、小窓のままでも続ける。 */
    @Test
    public void goesOnInTheSmallWindowAfterAStallAtTheStart() {
        at = 0;
        run(8);
        for (int k = 0; k < 100; k++) assertEquals(Step.WAIT, stop(true, false, true));
        small(50);
    }

    /** 読み込みが長くて中断とみなした後でも、また流れ始めたら続ける。 */
    @Test
    public void goesOnAfterALongStallAtTheStart() {
        at = 0;
        run(8);
        for (int k = 0; k < 300; k++) stop(true, false, true);
        assertTrue(i.resting());
        small(50);
    }

    /** 前の話で信用できると分かっていれば、次の話の出だしでも、止めたことがすぐ分かる。 */
    @Test
    public void trustCarriesOver() {
        i.trust(true);
        at = 0;
        run(3);
        for (int k = 0; k < 20; k++) stop(false, false, true);
        assertTrue(i.resting());
        small(50);
    }

    /** 小窓になると「一時停止」と申告したまま、流し続ける動画アプリ。位置と音が進んでいれば続ける。 */
    @Test
    public void goesOnWhenThePositionMovesWhilePaused() {
        run(100);
        for (int k = 0; k < 20; k++) stop(false, false, true);
        assertTrue(i.resting());
        int used = 0;
        for (int k = 0; k < 100; k++) {
            if (k % 5 == 0) at += 0.5;
            if (i.step(false, false, true, true, at, FILM, 1200, false, true, false) == Step.RUN) used++;
        }
        assertTrue("使った " + used, used > 80);
    }

    private void small(int n) {
        for (int k = 0; k < n; k++) {
            at += 0.18;
            assertEquals(Step.RUN, i.step(true, false, true, true, at, FILM, 1200, false, true, false));
        }
    }

    /** 状態の申告がなくても、ほかのアプリの音では再開しない。 */
    @Test
    public void unknownStateDoesNotGoOnWithOtherSounds() {
        for (int k = 0; k < 100; k++) i.step(false, false, true, true, Double.NaN, "", 0, false, false, false);
        for (int k = 0; k < 60; k++) i.step(false, false, false, false, Double.NaN, "", 0, false, true, false);
        for (int k = 0; k < 60; k++) assertEquals(Step.REST, i.step(false, false, true, true, Double.NaN, "", 0, false, true, false));
    }
}
