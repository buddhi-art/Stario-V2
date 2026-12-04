package com.stario.launcher.ui.dialogs;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class DialogBackgroundDimmingControllerTest {
    @Test
    public void computeQuantizedBlurRadius_respectsLowSpecAndZeroBounds() {
        assertEquals(0, DialogBackgroundDimmingController.computeQuantizedBlurRadius(1f, true));
        assertEquals(0, DialogBackgroundDimmingController.computeQuantizedBlurRadius(0.5f, true));
        assertEquals(0, DialogBackgroundDimmingController.computeQuantizedBlurRadius(0f, false));
        assertEquals(0, DialogBackgroundDimmingController.computeQuantizedBlurRadius(-0.3f, false));
    }

    @Test
    public void computeQuantizedBlurRadius_quantizesAndCapsAt48() {
        int prev = 0;
        for (int i = 1; i <= 20; i++) {
            float factor = i / 20f;
            int radius = DialogBackgroundDimmingController.computeQuantizedBlurRadius(factor, false);
            assertEquals(0, radius % 4);
            assertTrue(radius >= prev);
            assertTrue(radius <= 48);
            prev = radius;
        }
        assertEquals(48, DialogBackgroundDimmingController.computeQuantizedBlurRadius(1f, false));
        assertEquals(48, DialogBackgroundDimmingController.computeQuantizedBlurRadius(1.5f, false));
    }
}
