package com.github.tvbox.osc.live;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class LiveResolutionGateTest {
    @Test public void permitsRampButRejectsPersistentLowOrUnmeasuredVideo() {
        LiveResolutionGate gate = new LiveResolutionGate();
        assertFalse(gate.expired(0, 0));
        assertFalse(gate.expired(720, 7999));
        assertFalse(gate.expired(1080, 8000));
        assertFalse(gate.expired(1079, 9000));
        assertTrue(gate.expired(720, 17000));
        assertFalse(gate.expired(2160, 18000));
        assertFalse(gate.expired(0, 19000));
        assertTrue(gate.expired(0, 27000));
        gate.newSource();
        assertFalse(gate.expired(720, 28000));
    }

    @Test public void neverCyclesThroughRejectedOrDuplicateLines() {
        LiveResolutionGate gate = new LiveResolutionGate();
        List<String> urls = Arrays.asList("a", "a", "b");
        assertEquals(2, gate.next(urls, 0, true));
        gate.newSource();
        assertEquals(2, gate.next(urls, 1, false));
        assertEquals(-1, gate.next(urls, 2, true));
        gate.newChannel();
        assertEquals(0, gate.next(urls, 0, false));
        assertEquals(-1, gate.next(Arrays.asList("a"), 0, true));
    }
}
