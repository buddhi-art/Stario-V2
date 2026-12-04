package com.stario.launcher.ui.icons;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class IconRenderCacheTest {
    @Test
    public void quantizeRadiusPercent_clampsAndRoundsCorrectly() {
        assertEquals(0, IconRenderCache.quantizeRadiusPercent(-0.4f));
        assertEquals(0, IconRenderCache.quantizeRadiusPercent(0f));
        assertEquals(56, IconRenderCache.quantizeRadiusPercent(0.556f));
        assertEquals(100, IconRenderCache.quantizeRadiusPercent(1.0f));
        assertEquals(100, IconRenderCache.quantizeRadiusPercent(1.5f));
    }

    @Test
    public void buildCacheKey_distinguishesEveryVisualDimension() {
        String base = IconRenderCache.buildCacheKey(
                "com.example.app:0",
                180,
                PathCornerTreatmentAlgorithm.SQUIRCLE,
                0.85f,
                false,
                false,
                true,
                1
        );

        assertEquals(base, IconRenderCache.buildCacheKey(
                "com.example.app:0", 180, PathCornerTreatmentAlgorithm.SQUIRCLE,
                0.85f, false, false, true, 1));

        assertNotEquals(base, IconRenderCache.buildCacheKey(
                "com.example.app:0", 120, PathCornerTreatmentAlgorithm.SQUIRCLE,
                0.85f, false, false, true, 1));
        assertNotEquals(base, IconRenderCache.buildCacheKey(
                "com.example.app:0", 180, PathCornerTreatmentAlgorithm.REGULAR,
                0.85f, false, false, true, 1));
        assertNotEquals(base, IconRenderCache.buildCacheKey(
                "com.example.app:0", 180, PathCornerTreatmentAlgorithm.SQUIRCLE,
                0.50f, false, false, true, 1));
        assertNotEquals(base, IconRenderCache.buildCacheKey(
                "com.example.app:0", 180, PathCornerTreatmentAlgorithm.SQUIRCLE,
                0.85f, true, false, true, 1));
        assertNotEquals(base, IconRenderCache.buildCacheKey(
                "com.example.app:0", 180, PathCornerTreatmentAlgorithm.SQUIRCLE,
                0.85f, false, true, true, 1));
        assertNotEquals(base, IconRenderCache.buildCacheKey(
                "com.example.app:0", 180, PathCornerTreatmentAlgorithm.SQUIRCLE,
                0.85f, false, false, true, 2));
    }

    @Test
    public void computeCacheBudgetBytes_staysWithinBoundedRange() {
        int small = IconRenderCache.computeCacheBudgetBytes(16L * 1024L * 1024L);
        int medium = IconRenderCache.computeCacheBudgetBytes(128L * 1024L * 1024L);
        int huge = IconRenderCache.computeCacheBudgetBytes(1024L * 1024L * 1024L);

        assertEquals(4 * 1024 * 1024, small);
        assertEquals(8 * 1024 * 1024, medium);
        assertEquals(16 * 1024 * 1024, huge);
        assertTrue(small <= medium && medium <= huge);
    }

    @Test
    public void defaultIconShape_isOneUiSquircle() {
        assertEquals(PathCornerTreatmentAlgorithm.SQUIRCLE.ordinal(),
                PathCornerTreatmentAlgorithm.DEFAULT_PATH_ALGORITHM_ENTRY);
        assertEquals(PathCornerTreatmentAlgorithm.SQUIRCLE,
                PathCornerTreatmentAlgorithm.fromIdentifier(PathCornerTreatmentAlgorithm.DEFAULT_PATH_ALGORITHM_ENTRY));
    }
}
