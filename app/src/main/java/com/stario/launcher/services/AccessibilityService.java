/*
 * Copyright (C) 2025 Răzvan Albu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>
 */

package com.stario.launcher.services;

import android.view.accessibility.AccessibilityEvent;

import com.stario.launcher.controlpanel.overlay.ControlPanelHost;

public class AccessibilityService extends android.accessibilityservice.AccessibilityService {
    public static final int LOCK = 17467821;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        ControlPanelHost.INSTANCE.registerAccessibilityService(this);
        ControlPanelHost.INSTANCE.ensureServiceRunning(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null && event.getAction() == LOCK) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        ControlPanelHost.INSTANCE.registerAccessibilityService(null);
        super.onDestroy();
    }
}