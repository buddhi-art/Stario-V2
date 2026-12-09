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

package com.stario.launcher.preferences;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

import com.stario.launcher.Stario;
import com.stario.launcher.exceptions.NoExistingInstanceException;

public class Vibrations {
    private static final String TAG = "Vibrations";

    public static final String PREFERENCE_ENTRY = "com.stario.VIBRATIONS";
    private static volatile Vibrations instance;
    private final SharedPreferences settings;
    private final Vibrator vibrator;

    private Vibrations(Stario stario) {
        settings = stario.getSharedPreferences(Entry.STARIO);
        vibrator = (Vibrator) stario.getSystemService(Context.VIBRATOR_SERVICE);
    }

    public static void from(Stario activity) {
        if (instance == null) {
            synchronized (Vibrations.class) {
                if (instance == null) {
                    instance = new Vibrations(activity);
                }
            }
        }
    }

    public static Vibrations getInstance() throws NoExistingInstanceException {
        Vibrations current = instance;

        if (current == null) {
            throw new NoExistingInstanceException(Vibrations.class);
        }

        return current;
    }

    /**
     * Haptic feedback is a non-essential side effect of user interaction, so it must never be able
     * to crash the caller. Every UI call site should use this entry point instead of
     * {@link #getInstance()}: it stays silent until {@link #from(Stario)} has run and ignores
     * devices without a vibrator.
     */
    public static void tryVibrate() {
        Vibrations current = instance;

        if (current == null) {
            Log.w(TAG, "tryVibrate called before initialisation; ignoring haptic feedback.");
            return;
        }

        current.vibrate();
    }

    public void vibrate() {
        try {
            if (settings.getBoolean(PREFERENCE_ENTRY, true)) {
                vibrator.vibrate(
                        VibrationEffect.createOneShot(5, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception exception) {
            Log.w(TAG, "vibrate: haptic feedback failed", exception);
        }
    }
}
