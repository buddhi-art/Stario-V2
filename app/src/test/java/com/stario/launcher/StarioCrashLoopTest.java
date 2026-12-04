package com.stario.launcher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StarioCrashLoopTest {
    @Test
    public void crashLoopGuard_ignoresStaleCrashesAndTriggersOnlyOnRapidLoop() {
        long now = 100_000L;

        Stario.CrashLoopResult first = Stario.recordAndEvaluateCrashLoop("", now, 15_000L, 3);
        assertFalse(first.enterSafeMode);
        assertEquals("100000", first.nextSerializedTimestamps);

        Stario.CrashLoopResult second = Stario.recordAndEvaluateCrashLoop(
                first.nextSerializedTimestamps, now + 4_000L, 15_000L, 3);
        assertFalse(second.enterSafeMode);
        assertEquals("100000,104000", second.nextSerializedTimestamps);

        // Stale crashes older than 15s are evicted cleanly
        Stario.CrashLoopResult recoveredLater = Stario.recordAndEvaluateCrashLoop(
                "1000,2000", now + 30_000L, 15_000L, 3);
        assertFalse(recoveredLater.enterSafeMode);
        assertEquals(String.valueOf(now + 30_000L), recoveredLater.nextSerializedTimestamps);

        // Third crash within 15s triggers safe mode and clears log
        Stario.CrashLoopResult third = Stario.recordAndEvaluateCrashLoop(
                second.nextSerializedTimestamps, now + 8_000L, 15_000L, 3);
        assertTrue(third.enterSafeMode);
        assertEquals("", third.nextSerializedTimestamps);
    }
}
