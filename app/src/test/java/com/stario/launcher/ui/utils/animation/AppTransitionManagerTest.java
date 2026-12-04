package com.stario.launcher.ui.utils.animation;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AppTransitionManagerTest {
    @Test
    public void computeHomeRecessScale_interpolatesAndClampsSmoothly() {
        assertEquals(1.0f, AppTransitionManager.computeHomeRecessScale(-0.5f), 1e-5f);
        assertEquals(1.0f, AppTransitionManager.computeHomeRecessScale(0.0f), 1e-5f);
        assertEquals(AppTransitionManager.HOME_RECESS_SCALE,
                AppTransitionManager.computeHomeRecessScale(1.0f), 1e-5f);
        assertEquals(AppTransitionManager.HOME_RECESS_SCALE,
                AppTransitionManager.computeHomeRecessScale(2.0f), 1e-5f);

        float mid = AppTransitionManager.computeHomeRecessScale(0.5f);
        assertTrue(mid < 1.0f && mid > AppTransitionManager.HOME_RECESS_SCALE);
    }

    @Test
    public void computeHomeRecessAlpha_interpolatesAndClampsSmoothly() {
        assertEquals(1.0f, AppTransitionManager.computeHomeRecessAlpha(0.0f), 1e-5f);
        assertEquals(AppTransitionManager.HOME_RECESS_ALPHA,
                AppTransitionManager.computeHomeRecessAlpha(1.0f), 1e-5f);
        assertEquals(AppTransitionManager.HOME_RECESS_ALPHA,
                AppTransitionManager.computeHomeRecessAlpha(5.0f), 1e-5f);
    }
}
