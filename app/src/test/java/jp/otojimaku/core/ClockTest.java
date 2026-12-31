package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ClockTest {
    private final List<double[]> marks = new ArrayList<>();

    private void add(double from, double to, double gap) {
        for (double p = from; p < to; p += 1.8) marks.add(new double[] {p + gap, p});
    }

    @Test
    public void unsteadyReportsAreEvenedOut() {
        add(0, 100, -2);
        for (int i = 0; i < marks.size(); i += 4) marks.get(i)[1] += 0.9;
        assertEquals(48, Clock.learned(marks, 50), 0.05);
        assertTrue(Double.isNaN(Clock.learned(marks, 200)));
        assertTrue(Double.isNaN(Clock.learned(marks, Double.NaN)));
        assertTrue(Double.isNaN(Clock.learned(new ArrayList<>(), 5)));
    }

    /** 中断した所の前と後で、ずれが違っても、混ざらない。 */
    @Test
    public void theTwoSidesOfAJoinAreNotMixed() {
        add(0, 15, -2.3);
        marks.add(new double[] {12.7, Clock.JOIN});
        add(15.2, 60, -0.5);
        assertEquals(2.7, Clock.learned(marks, 5), 0.01);
        assertEquals(19.5, Clock.learned(marks, 20), 0.01);
    }
}
