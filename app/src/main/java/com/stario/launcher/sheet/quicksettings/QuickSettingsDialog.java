package com.stario.launcher.sheet.quicksettings;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.stario.launcher.controlpanel.overlay.ControlPanelHost;
import com.stario.launcher.controlpanel.ui.panel.QuickSettingsComposeBridge;
import com.stario.launcher.sheet.SheetDialogFragment;
import com.stario.launcher.sheet.SheetType;
import com.stario.launcher.sheet.behavior.SheetBehavior;
import com.stario.launcher.ui.Measurements;

/**
 * Hosts the One UI 9 Control Panel inside Stario's TOP_SHEET slot, replacing the legacy
 * XML quick settings implementation while keeping SheetBehavior swipe-down compatibility.
 */
public class QuickSettingsDialog extends SheetDialogFragment {
    private static final int SHEET_CALLBACK_HASH = 4918273;

    private QuickSettingsComposeBridge.SheetControlPanelHolder panelHolder;
    private View rootView;

    public QuickSettingsDialog() {
        super();
    }

    public QuickSettingsDialog(SheetType type) {
        super(type);
    }

    public static String getName() {
        return "Control Panel";
    }

    @Override
    public boolean requiresEagerInitialization() {
        return false;
    }

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        ControlPanelHost.INSTANCE.syncThemeFromContext(context);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        panelHolder = QuickSettingsComposeBridge.createSheetComposeView(
                requireContext(),
                () -> hide(true)
        );
        rootView = panelHolder.view;
        ensureRootHeightMatchesScreen();
        setupSheetCallbacks();

        setOnBackPressed(() -> {
            if (ControlPanelHost.INSTANCE.closeSheet()) {
                return false;
            }
            hide(true);
            return false;
        });

        return rootView;
    }

    private void ensureRootHeightMatchesScreen() {
        if (rootView == null) {
            return;
        }
        int screenHeight = Measurements.getHeight();
        if (screenHeight > 0) {
            ViewGroup.LayoutParams lp = rootView.getLayoutParams();
            if (lp == null) {
                lp = new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, screenHeight);
            } else {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = screenHeight;
            }
            rootView.setLayoutParams(lp);
        }
    }

    private boolean statusBarHidden = false;

    @Override
    public void onStart() {
        super.onStart();
        if (!statusBarHidden) {
            statusBarHidden = true;
            QuickSettingsComposeBridge.setDialogSystemStatusBarVisible(getDialog(), false);
        }
    }

    private void setupSheetCallbacks() {
        addOnShowListener(() -> {
            statusBarHidden = true;
            QuickSettingsComposeBridge.setDialogSystemStatusBarVisible(getDialog(), false);
            View parent = rootView != null ? (View) rootView.getParent() : null;
            View coordinator = parent != null ? (View) parent.getParent() : null;
            if (coordinator != null && coordinator.getHeight() > 0 && rootView != null) {
                ViewGroup.LayoutParams lp = rootView.getLayoutParams();
                if (lp != null && lp.height != coordinator.getHeight()) {
                    lp.height = coordinator.getHeight();
                    lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    rootView.setLayoutParams(lp);
                }
            }

            SheetBehavior<?> behavior = getBehavior();
            if (behavior != null) {
                behavior.addSheetCallback(new SheetBehavior.SheetCallback() {
                    @Override
                    public void onSlide(@NonNull View sheet, float slideOffset) {
                        if (slideOffset > 0.05f && !statusBarHidden) {
                            statusBarHidden = true;
                            QuickSettingsComposeBridge.setDialogSystemStatusBarVisible(getDialog(), false);
                        }
                        if (panelHolder != null) {
                            panelHolder.updateSlideProgress(slideOffset);
                        }
                    }

                    @Override
                    public void onStateChanged(@NonNull View sheet, int newState) {
                        if (newState == SheetBehavior.STATE_EXPANDED) {
                            statusBarHidden = true;
                            QuickSettingsComposeBridge.setDialogSystemStatusBarVisible(getDialog(), false);
                            if (panelHolder != null) {
                                panelHolder.updateSlideProgress(1f);
                            }
                        } else if (newState == SheetBehavior.STATE_COLLAPSED) {
                            statusBarHidden = false;
                            QuickSettingsComposeBridge.setDialogSystemStatusBarVisible(getDialog(), true);
                            ControlPanelHost.INSTANCE.closeSheet();
                        }
                    }

                    @Override
                    public int hashCode() {
                        return SHEET_CALLBACK_HASH;
                    }

                    @Override
                    public boolean equals(@Nullable Object obj) {
                        return obj != null && obj.hashCode() == SHEET_CALLBACK_HASH;
                    }
                });
            }
        });
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (getContext() != null) {
            ControlPanelHost.INSTANCE.syncThemeFromContext(getContext());
        }
        ensureRootHeightMatchesScreen();
    }

    @Override
    public void onDestroyView() {
        panelHolder = null;
        rootView = null;
        super.onDestroyView();
    }
}
