/*
 * Copyright (C) 2026 Răzvan Albu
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

package com.stario.launcher.utils;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.stario.launcher.Stario;
import com.stario.launcher.hidden.RemoteTransitionHelper;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.ui.utils.UiUtils;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class RootManager {
    private static final String TAG = "RootManager";

    public static final String PREF_ROOT_MODE = "com.stario.ROOT_MODE";
    public static final String PREF_ROOT_SCREEN_LOCK = "com.stario.ROOT_SCREEN_LOCK";
    public static final String PREF_ROOT_REMOTE_TRANSITIONS = "com.stario.ROOT_REMOTE_TRANSITIONS";

    public static final String PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS =
            RemoteTransitionHelper.PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS;

    private static final String MODULE_ID = "stario_privapp";
    private static final String MODULES_BASE_DIR = "/data/adb/modules";
    private static final String MODULE_DIR = MODULES_BASE_DIR + "/" + MODULE_ID;
    private static final String MODULE_STAGE_DIR = MODULES_BASE_DIR + "/." + MODULE_ID + "_tmp";
    private static final String BACKUP_DIR = "/data/adb/" + MODULE_ID + "_backup";
    private static final String BACKUP_PREV_MODULE_DIR = BACKUP_DIR + "/previous_module";
    private static final String BACKUP_RESCUE_ZIP_PATH = BACKUP_DIR + "/stario_privapp_rescue.zip";
    private static final String BACKUP_RESTORE_SCRIPT_PATH = BACKUP_DIR + "/restore_stock.sh";
    private static final String BACKUP_META_PATH = BACKUP_DIR + "/backup_meta.txt";
    private static final long MIN_FREE_SPACE_OVERHEAD_BYTES = 16L * 1024L * 1024L;

    private static final long SU_QUICK_TIMEOUT_SECONDS = 5L;
    private static final long SU_IO_TIMEOUT_SECONDS = 25L;
    private static final Pattern SAFE_PACKAGE_PATTERN = Pattern.compile("^[a-zA-Z0-9_.]+$");

    public enum RootProvider {
        NONE,
        MAGISK,
        KERNELSU,
        APATCH,
        GENERIC_SU
    }

    public enum ModuleState {
        UNSUPPORTED,
        NOT_INSTALLED,
        PENDING_REBOOT_INSTALL,
        ACTIVE,
        PENDING_REBOOT_REMOVE,
        AUTO_DISABLED_BOOTLOOP,
        PRIVILEGED_EXTERNAL
    }

    public static final class RootStatus {
        public final boolean rooted;
        public final RootProvider provider;
        public final boolean privilegedPermissionGranted;
        public final boolean installedAsPrivApp;
        public final ModuleState moduleState;
        public final boolean backupAvailable;
        public final boolean previousModuleBackupAvailable;
        @Nullable
        public final String backupTimestamp;
        @Nullable
        public final String autoDisableReason;

        public RootStatus(boolean rooted,
                          RootProvider provider,
                          boolean privilegedPermissionGranted,
                          boolean installedAsPrivApp,
                          ModuleState moduleState,
                          boolean backupAvailable,
                          boolean previousModuleBackupAvailable,
                          @Nullable String backupTimestamp,
                          @Nullable String autoDisableReason) {
            this.rooted = rooted;
            this.provider = provider;
            this.privilegedPermissionGranted = privilegedPermissionGranted;
            this.installedAsPrivApp = installedAsPrivApp;
            this.moduleState = moduleState;
            this.backupAvailable = backupAvailable;
            this.previousModuleBackupAvailable = previousModuleBackupAvailable;
            this.backupTimestamp = backupTimestamp;
            this.autoDisableReason = autoDisableReason;
        }
    }

    public static final class ActionResult {
        public final boolean success;
        public final String message;

        public ActionResult(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }

    public interface Callback<T> {
        void onResult(T result);
    }

    private static volatile RootManager instance;

    private final Context appContext;
    private final SharedPreferences rootPrefs;
    private final ExecutorService executor;
    private volatile RootStatus cachedStatus;

    private RootManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.rootPrefs = getRootPreferences(this.appContext);
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Stario-Root");
            t.setDaemon(true);
            return t;
        });
    }

    public static RootManager getInstance(@NonNull Context context) {
        RootManager current = instance;
        if (current == null) {
            synchronized (RootManager.class) {
                current = instance;
                if (current == null) {
                    current = new RootManager(context);
                    instance = current;
                }
            }
        }
        return current;
    }

    private static SharedPreferences getRootPreferences(@NonNull Context context) {
        if (context instanceof Stario) {
            return ((Stario) context).getSharedPreferences(Entry.ROOT);
        }
        return context.getSharedPreferences(Entry.ROOT.toString(), Context.MODE_PRIVATE);
    }

    public boolean isRootModeEnabled() {
        return rootPrefs.getBoolean(PREF_ROOT_MODE, false);
    }

    public void setRootModeEnabled(boolean enabled) {
        rootPrefs.edit().putBoolean(PREF_ROOT_MODE, enabled).apply();
    }

    public boolean isRootScreenLockEnabled() {
        return isRootModeEnabled() && rootPrefs.getBoolean(PREF_ROOT_SCREEN_LOCK, false);
    }

    public void setRootScreenLockEnabled(boolean enabled) {
        rootPrefs.edit().putBoolean(PREF_ROOT_SCREEN_LOCK, enabled).apply();
    }

    public boolean isRemoteTransitionsEnabled() {
        if (!hasRemoteTransitionPermission()) {
            return false;
        }
        return rootPrefs.getBoolean(PREF_ROOT_REMOTE_TRANSITIONS, true);
    }

    public void setRemoteTransitionsEnabled(boolean enabled) {
        rootPrefs.edit().putBoolean(PREF_ROOT_REMOTE_TRANSITIONS, enabled).apply();
    }

    public boolean hasRemoteTransitionPermission() {
        try {
            return appContext.checkSelfPermission(PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable exception) {
            Log.w(TAG, "hasRemoteTransitionPermission: permission check failed", exception);
            return false;
        }
    }

    public boolean isInstalledAsPrivApp() {
        try {
            ApplicationInfo info = appContext.getApplicationInfo();
            String sourceDir = info.sourceDir;
            return sourceDir != null && (sourceDir.startsWith("/system/priv-app/")
                    || sourceDir.startsWith("/system_ext/priv-app/")
                    || sourceDir.startsWith("/product/priv-app/")
                    || sourceDir.startsWith("/vendor/priv-app/"));
        } catch (Throwable exception) {
            Log.w(TAG, "isInstalledAsPrivApp: could not resolve application info", exception);
            return false;
        }
    }

    @Nullable
    public RootStatus getCachedStatus() {
        return cachedStatus;
    }

    public void refreshStatusAsync(@Nullable Callback<RootStatus> callback) {
        executor.execute(() -> {
            RootStatus status = queryStatusSync();
            cachedStatus = status;
            if (callback != null) {
                UiUtils.post(() -> callback.onResult(status));
            }
        });
    }

    @NonNull
    public RootStatus queryStatusSync() {
        boolean privPerm = hasRemoteTransitionPermission();
        boolean privApp = isInstalledAsPrivApp();

        CommandResult idRes = runSuCommand("id", SU_QUICK_TIMEOUT_SECONDS);
        boolean rooted = idRes.exitCode == 0 && idRes.output.contains("uid=0");

        if (!rooted) {
            ModuleState state = privPerm ? ModuleState.PRIVILEGED_EXTERNAL : ModuleState.UNSUPPORTED;
            return new RootStatus(false, RootProvider.NONE, privPerm, privApp, state,
                    false, false, null, null);
        }

        CommandResult probeRes = runSuCommand(
                "if [ -d /data/adb/ksu ]; then echo KSU; " +
                        "elif [ -d /data/adb/ap ]; then echo AP; " +
                        "elif command -v magisk >/dev/null 2>&1 || [ -d /data/adb/magisk ]; then echo MAGISK; " +
                        "else echo SU; fi; " +
                        "if [ -d " + MODULES_BASE_DIR + " ]; then echo MOD_BASE=1; else echo MOD_BASE=0; fi; " +
                        "if [ -d " + MODULE_DIR + " ]; then echo MOD_DIR=1; else echo MOD_DIR=0; fi; " +
                        "if [ -f " + MODULE_DIR + "/remove ]; then echo MOD_RM=1; else echo MOD_RM=0; fi; " +
                        "if [ -f " + MODULE_DIR + "/disable ]; then echo MOD_DIS=1; else echo MOD_DIS=0; fi; " +
                        "if [ -d " + MODULE_DIR + "/.system_disabled ]; then echo MOD_SYSDIS=1; else echo MOD_SYSDIS=0; fi; " +
                        "if [ -f " + MODULE_DIR + "/.auto_disabled ]; then echo AUTODIS=$(cat " + MODULE_DIR + "/.auto_disabled); fi; " +
                        "if [ -f " + MODULE_DIR + "/system/etc/permissions/privapp-permissions-" + appContext.getPackageName() + ".xml ]; then echo MOD_XML=1; else echo MOD_XML=0; fi; " +
                        "if [ -f " + MODULE_DIR + "/.stario_meta ]; then echo META=$(cat " + MODULE_DIR + "/.stario_meta); fi; " +
                        "if [ -f " + BACKUP_RESTORE_SCRIPT_PATH + " ] || [ -f " + BACKUP_RESCUE_ZIP_PATH + " ]; then echo BAK=1; else echo BAK=0; fi; " +
                        "if [ -d " + BACKUP_PREV_MODULE_DIR + " ]; then echo BAK_PREV=1; else echo BAK_PREV=0; fi; " +
                        "if [ -f " + BACKUP_META_PATH + " ]; then grep '^backup_date=' " + BACKUP_META_PATH + " | head -n 1; fi",
                SU_QUICK_TIMEOUT_SECONDS
        );

        RootProvider provider = RootProvider.GENERIC_SU;
        boolean hasModulesBase = false;
        boolean hasModuleDir = false;
        boolean hasRemoveMarker = false;
        boolean hasDisableMarker = false;
        boolean hasSystemDisabled = false;
        boolean hasVariantXml = false;
        boolean backupAvailable = false;
        boolean previousBackupAvailable = false;
        String metaLine = null;
        String autoDisableReason = null;
        String backupTimestamp = null;

        if (probeRes.exitCode == 0) {
            for (String line : probeRes.output.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("META=")) {
                    metaLine = trimmed.substring("META=".length());
                    continue;
                }
                if (trimmed.startsWith("AUTODIS=")) {
                    autoDisableReason = trimmed.substring("AUTODIS=".length());
                    continue;
                }
                if (trimmed.startsWith("backup_date=")) {
                    backupTimestamp = trimmed.substring("backup_date=".length());
                    continue;
                }
                switch (trimmed) {
                    case "KSU":
                        provider = RootProvider.KERNELSU;
                        break;
                    case "AP":
                        provider = RootProvider.APATCH;
                        break;
                    case "MAGISK":
                        provider = RootProvider.MAGISK;
                        break;
                    case "MOD_BASE=1":
                        hasModulesBase = true;
                        break;
                    case "MOD_DIR=1":
                        hasModuleDir = true;
                        break;
                    case "MOD_RM=1":
                        hasRemoveMarker = true;
                        break;
                    case "MOD_DIS=1":
                        hasDisableMarker = true;
                        break;
                    case "MOD_SYSDIS=1":
                        hasSystemDisabled = true;
                        break;
                    case "MOD_XML=1":
                        hasVariantXml = true;
                        break;
                    case "BAK=1":
                        backupAvailable = true;
                        break;
                    case "BAK_PREV=1":
                        previousBackupAvailable = true;
                        break;
                    default:
                        break;
                }
            }
        }

        String expectedMeta = getExpectedModuleMeta();
        boolean moduleMatchesCurrentApk = hasVariantXml && expectedMeta.equals(metaLine);

        ModuleState moduleState;
        if (!hasModulesBase && !hasModuleDir) {
            moduleState = privPerm ? ModuleState.PRIVILEGED_EXTERNAL : ModuleState.UNSUPPORTED;
        } else if (hasModuleDir) {
            if (hasRemoveMarker) {
                moduleState = ModuleState.PENDING_REBOOT_REMOVE;
            } else if ((autoDisableReason != null && !autoDisableReason.isEmpty())
                    || (hasDisableMarker && hasSystemDisabled)) {
                moduleState = ModuleState.AUTO_DISABLED_BOOTLOOP;
            } else if (privPerm && privApp && moduleMatchesCurrentApk && !hasDisableMarker) {
                moduleState = ModuleState.ACTIVE;
            } else {
                moduleState = ModuleState.PENDING_REBOOT_INSTALL;
            }
        } else {
            moduleState = privPerm ? ModuleState.PRIVILEGED_EXTERNAL : ModuleState.NOT_INSTALLED;
        }

        return new RootStatus(true, provider, privPerm, privApp, moduleState,
                backupAvailable, previousBackupAvailable, backupTimestamp, autoDisableReason);
    }

    public void verifyRootAccessAsync(@NonNull Callback<Boolean> callback) {
        executor.execute(() -> {
            CommandResult res = runSuCommand("id", SU_QUICK_TIMEOUT_SECONDS);
            boolean rooted = res.exitCode == 0 && res.output.contains("uid=0");
            if (!rooted) {
                setRootModeEnabled(false);
            }
            cachedStatus = queryStatusSync();
            UiUtils.post(() -> callback.onResult(rooted));
        });
    }

    public void lockScreenAsync(@Nullable Callback<Boolean> callback) {
        runRootBoolCommandAsync("input keyevent 223 || input keyevent 26", callback);
    }

    public void forceStopPackageAsync(@NonNull String packageName, @Nullable Callback<Boolean> callback) {
        if (!SAFE_PACKAGE_PATTERN.matcher(packageName).matches()) {
            if (callback != null) {
                UiUtils.post(() -> callback.onResult(false));
            }
            return;
        }
        runRootBoolCommandAsync("am force-stop " + packageName, callback);
    }

    public void rebootAsync(@Nullable Callback<Boolean> callback) {
        rebootToModeAsync(null, callback);
    }

    public void rebootToModeAsync(@Nullable String mode, @Nullable Callback<Boolean> callback) {
        final String command;
        if ("recovery".equals(mode)) {
            command = "svc power reboot recovery || reboot recovery";
        } else if ("bootloader".equals(mode)) {
            command = "svc power reboot bootloader || reboot bootloader";
        } else {
            command = "svc power reboot || reboot";
        }
        runRootBoolCommandAsync(command, callback);
    }

    public void setWifiEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        String cmd = enabled
                ? "svc wifi enable || cmd wifi set-wifi-enabled enabled"
                : "svc wifi disable || cmd wifi set-wifi-enabled disabled";
        runRootBoolCommandAsync(cmd, callback);
    }

    public void setMobileDataEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        String cmd = enabled
                ? "svc data enable || cmd phone data enable"
                : "svc data disable || cmd phone data disable";
        runRootBoolCommandAsync(cmd, callback);
    }

    public void setBluetoothEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        String cmd = enabled
                ? "svc bluetooth enable || cmd bluetooth_manager enable"
                : "svc bluetooth disable || cmd bluetooth_manager disable";
        runRootBoolCommandAsync(cmd, callback);
    }

    public void setNfcEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        runRootBoolCommandAsync(enabled ? "svc nfc enable" : "svc nfc disable", callback);
    }

    public void setAirplaneModeEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        String state = enabled ? "1" : "0";
        String boolStr = enabled ? "true" : "false";
        String cmd = "cmd connectivity airplane-mode " + (enabled ? "enable" : "disable")
                + " || (settings put global airplane_mode_on " + state
                + " && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state " + boolStr + ")";
        runRootBoolCommandAsync(cmd, callback);
    }

    public void setLocationEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        runRootBoolCommandAsync("settings put secure location_mode " + (enabled ? "3" : "0"), callback);
    }

    public void setDarkModeEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        runRootBoolCommandAsync("cmd uimode night " + (enabled ? "yes" : "no"), callback);
    }

    public void setBatterySaverEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        String val = enabled ? "1" : "0";
        runRootBoolCommandAsync("cmd power set-mode " + val + " || settings put global low_power " + val, callback);
    }

    public void setAutoRotateEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        runRootBoolCommandAsync("settings put system accelerometer_rotation " + (enabled ? "1" : "0"), callback);
    }

    public void setScreenBrightnessAsync(int brightness, @Nullable Callback<Boolean> callback) {
        int clamped = Math.max(1, Math.min(255, brightness));
        runRootBoolCommandAsync("settings put system screen_brightness " + clamped, callback);
    }

    public void setAutoBrightnessEnabledAsync(boolean enabled, @Nullable Callback<Boolean> callback) {
        runRootBoolCommandAsync("settings put system screen_brightness_mode " + (enabled ? "1" : "0"), callback);
    }

    private void runRootBoolCommandAsync(@NonNull String command, @Nullable Callback<Boolean> callback) {
        executor.execute(() -> {
            CommandResult res = runSuCommand(command, SU_QUICK_TIMEOUT_SECONDS);
            boolean ok = res.exitCode == 0;
            if (callback != null) {
                UiUtils.post(() -> callback.onResult(ok));
            }
        });
    }

    public void installSystemizeModuleAsync(@NonNull Callback<ActionResult> callback) {
        executor.execute(() -> {
            ActionResult result = installSystemizeModuleSync();
            cachedStatus = queryStatusSync();
            UiUtils.post(() -> callback.onResult(result));
        });
    }

    @NonNull
    private ActionResult installSystemizeModuleSync() {
        CommandResult rootCheck = runSuCommand("id", SU_QUICK_TIMEOUT_SECONDS);
        if (rootCheck.exitCode != 0 || !rootCheck.output.contains("uid=0")) {
            return new ActionResult(false, "Root access unavailable or denied.");
        }

        String packageName = appContext.getPackageName();
        if (!SAFE_PACKAGE_PATTERN.matcher(packageName).matches()) {
            return new ActionResult(false, "Unsafe package name.");
        }

        ApplicationInfo appInfo = appContext.getApplicationInfo();
        String apkPath = appInfo.sourceDir;
        if (apkPath == null || apkPath.isEmpty()) {
            return new ActionResult(false, "Could not resolve Stario APK path.");
        }
        File mainApkFile = new File(apkPath);
        if (!mainApkFile.exists() || !mainApkFile.canRead() || mainApkFile.length() <= 0) {
            return new ActionResult(false, "Main APK file is unreadable or empty.");
        }

        // Collect splits and verify every file exists and is non-empty before touching /data/adb/modules
        List<File> splitFiles = new ArrayList<>();
        long totalPayloadBytes = mainApkFile.length();
        if (appInfo.splitSourceDirs != null) {
            for (String splitPath : appInfo.splitSourceDirs) {
                if (splitPath == null || !splitPath.endsWith(".apk")) {
                    continue;
                }
                File splitFile = new File(splitPath);
                if (!splitFile.exists() || !splitFile.canRead() || splitFile.length() <= 0) {
                    return new ActionResult(false, "Split APK missing or unreadable: " + splitFile.getName());
                }
                if (!SAFE_PACKAGE_PATTERN.matcher(splitFile.getName()).matches()) {
                    return new ActionResult(false, "Unsafe split APK filename: " + splitFile.getName());
                }
                splitFiles.add(splitFile);
                totalPayloadBytes += splitFile.length();
            }
        }

        // Pre-flight disk space check (require 2x payload + 16MB margin for atomic staging + backup)
        long usableBytes = appContext.getFilesDir().getUsableSpace();
        long requiredBytes = (totalPayloadBytes * 2L) + MIN_FREE_SPACE_OVERHEAD_BYTES;
        if (usableBytes > 0 && usableBytes < requiredBytes) {
            return new ActionResult(false, "Insufficient free storage on /data to safely stage module and backup.");
        }

        // Audit every privileged permission in the APK so PermissionManagerService never panics on boot
        Set<String> extraPrivilegedToDeny = collectExtraPrivilegedPermissions(packageName);

        File stageDir = new File(appContext.getCacheDir(), MODULE_ID + "_stage");
        deleteRecursive(stageDir);
        if (!stageDir.mkdirs()) {
            return new ActionResult(false, "Failed to create staging directory.");
        }

        try {
            // 1. Always create / update pre-install backup and rescue tools first
            ActionResult backupRes = createBackupInternalSync(stageDir, packageName);
            if (!backupRes.success) {
                return new ActionResult(false, "Pre-install backup failed; aborting module install: " + backupRes.message);
            }

            // 2. Stage module payload and watchdog scripts
            String moduleProp = "id=" + MODULE_ID + "\n"
                    + "name=Stario Privileged Mode\n"
                    + "version=v2.0\n"
                    + "versionCode=2\n"
                    + "author=Stario\n"
                    + "description=Systemizes Stario as a privileged app with built-in bootloop watchdog protection.\n";
            writeStringFile(new File(stageDir, "module.prop"), moduleProp);

            String permissionsXml = buildPrivAppPermissionsXml(packageName, extraPrivilegedToDeny);
            String xmlFileName = "privapp-permissions-" + packageName + ".xml";
            writeStringFile(new File(stageDir, xmlFileName), permissionsXml);
            writeStringFile(new File(stageDir, ".stario_meta"), getExpectedModuleMeta());
            writeStringFile(new File(stageDir, ".boot_attempts"), "0\n");
            writeStringFile(new File(stageDir, "post-fs-data.sh"), buildPostFsDataScript());
            writeStringFile(new File(stageDir, "service.sh"), buildServiceWatchdogScript());
            writeStringFile(new File(stageDir, "uninstall.sh"), buildUninstallScript());

            String stagedProp = quoteShellArg(new File(stageDir, "module.prop").getAbsolutePath());
            String stagedXml = quoteShellArg(new File(stageDir, xmlFileName).getAbsolutePath());
            String stagedMeta = quoteShellArg(new File(stageDir, ".stario_meta").getAbsolutePath());
            String stagedAttempts = quoteShellArg(new File(stageDir, ".boot_attempts").getAbsolutePath());
            String stagedPostFs = quoteShellArg(new File(stageDir, "post-fs-data.sh").getAbsolutePath());
            String stagedService = quoteShellArg(new File(stageDir, "service.sh").getAbsolutePath());
            String stagedUninstall = quoteShellArg(new File(stageDir, "uninstall.sh").getAbsolutePath());

            String mainApkName = splitFiles.isEmpty() ? "Stario.apk" : "base.apk";
            String stagePrivAppDir = MODULE_STAGE_DIR + "/system/priv-app/Stario";
            String stageXmlTarget = MODULE_STAGE_DIR + "/system/etc/permissions/" + xmlFileName;
            String stageMainApkTarget = stagePrivAppDir + "/" + mainApkName;

            // Stage everything in MODULE_STAGE_DIR, verify byte sizes, then atomically swap into MODULE_DIR
            StringBuilder cmd = new StringBuilder();
            cmd.append("if [ ! -d ").append(MODULES_BASE_DIR).append(" ]; then echo NO_MODULES_DIR; exit 2; fi; ");
            cmd.append("rm -rf ").append(MODULE_STAGE_DIR).append(" && ");
            cmd.append("mkdir -p ").append(quoteShellArg(stagePrivAppDir)).append(" ")
                    .append(quoteShellArg(MODULE_STAGE_DIR + "/system/etc/permissions")).append(" && ");
            cmd.append("cp -f ").append(stagedProp).append(" ").append(MODULE_STAGE_DIR).append("/module.prop && ");
            cmd.append("cp -f ").append(stagedMeta).append(" ").append(MODULE_STAGE_DIR).append("/.stario_meta && ");
            cmd.append("cp -f ").append(stagedAttempts).append(" ").append(MODULE_STAGE_DIR).append("/.boot_attempts && ");
            cmd.append("cp -f ").append(stagedPostFs).append(" ").append(MODULE_STAGE_DIR).append("/post-fs-data.sh && ");
            cmd.append("cp -f ").append(stagedService).append(" ").append(MODULE_STAGE_DIR).append("/service.sh && ");
            cmd.append("cp -f ").append(stagedUninstall).append(" ").append(MODULE_STAGE_DIR).append("/uninstall.sh && ");
            cmd.append("cp -f ").append(stagedXml).append(" ").append(quoteShellArg(stageXmlTarget)).append(" && ");
            cmd.append("cp -f ").append(quoteShellArg(apkPath)).append(" ").append(quoteShellArg(stageMainApkTarget)).append(" && ");
            cmd.append("[ \"$(wc -c < ").append(quoteShellArg(stageMainApkTarget)).append(")\" = \"").append(mainApkFile.length()).append("\" ] && ");

            for (File splitFile : splitFiles) {
                String splitTarget = stagePrivAppDir + "/" + splitFile.getName();
                cmd.append("cp -f ").append(quoteShellArg(splitFile.getAbsolutePath())).append(" ")
                        .append(quoteShellArg(splitTarget)).append(" && ");
                cmd.append("[ \"$(wc -c < ").append(quoteShellArg(splitTarget)).append(")\" = \"")
                        .append(splitFile.length()).append("\" ] && ");
                cmd.append("chmod 0644 ").append(quoteShellArg(splitTarget)).append(" && ");
            }

            // Copy native libraries if present
            if (appInfo.nativeLibraryDir != null) {
                File nativeDir = new File(appInfo.nativeLibraryDir);
                File[] libs = nativeDir.listFiles((dir, name) -> name.endsWith(".so"));
                if (libs != null && libs.length > 0) {
                    String abi = nativeDir.getName();
                    if (SAFE_PACKAGE_PATTERN.matcher(abi).matches()) {
                        String libTargetDir = stagePrivAppDir + "/lib/" + abi;
                        cmd.append("mkdir -p ").append(quoteShellArg(libTargetDir)).append(" && ");
                        cmd.append("cp -f ").append(quoteShellArg(nativeDir.getAbsolutePath())).append("/*.so ")
                                .append(quoteShellArg(libTargetDir)).append("/ && ");
                    }
                }
            }

            cmd.append("[ -s ").append(quoteShellArg(stageXmlTarget)).append(" ] && ");
            cmd.append("chmod 0755 ").append(MODULE_STAGE_DIR).append(" && ");
            cmd.append("chmod 0755 ").append(MODULE_STAGE_DIR).append("/post-fs-data.sh ")
                    .append(MODULE_STAGE_DIR).append("/service.sh ")
                    .append(MODULE_STAGE_DIR).append("/uninstall.sh && ");
            cmd.append("chmod 0644 ").append(MODULE_STAGE_DIR).append("/module.prop ")
                    .append(MODULE_STAGE_DIR).append("/.stario_meta ")
                    .append(MODULE_STAGE_DIR).append("/.boot_attempts && ");
            cmd.append("chmod -R 0755 ").append(MODULE_STAGE_DIR).append("/system && ");
            cmd.append("chmod 0644 ").append(quoteShellArg(stageMainApkTarget)).append(" ")
                    .append(quoteShellArg(stageXmlTarget)).append(" && ");
            cmd.append("(chcon -R u:object_r:system_file:s0 ").append(MODULE_STAGE_DIR).append("/system 2>/dev/null || true) && ");
            cmd.append("rm -rf ").append(MODULE_DIR).append(" && ");
            cmd.append("mv ").append(MODULE_STAGE_DIR).append(" ").append(MODULE_DIR).append(" && sync");

            CommandResult res = runSuCommand(cmd.toString(), SU_IO_TIMEOUT_SECONDS);
            if (res.exitCode == 2 || res.output.contains("NO_MODULES_DIR")) {
                runSuCommand("rm -rf " + MODULE_STAGE_DIR, SU_QUICK_TIMEOUT_SECONDS);
                return new ActionResult(false, "Magisk, KernelSU, or APatch modules directory (/data/adb/modules) not found.");
            }
            if (res.exitCode != 0) {
                runSuCommand("rm -rf " + MODULE_STAGE_DIR, SU_QUICK_TIMEOUT_SECONDS);
                return new ActionResult(false, "Module installation failed safely (existing setup untouched): " + res.output.trim());
            }

            setRootModeEnabled(true);
            setRemoteTransitionsEnabled(true);
            return new ActionResult(true, "Systemize module installed with bootloop watchdog and backup. Reboot to apply.");
        } catch (IOException e) {
            Log.e(TAG, "installSystemizeModuleSync failed", e);
            return new ActionResult(false, "Failed to stage module files: " + e.getMessage());
        } finally {
            deleteRecursive(stageDir);
        }
    }

    public void createBackupAsync(@NonNull Callback<ActionResult> callback) {
        executor.execute(() -> {
            ActionResult result = createBackupSync();
            cachedStatus = queryStatusSync();
            UiUtils.post(() -> callback.onResult(result));
        });
    }

    @NonNull
    private ActionResult createBackupSync() {
        CommandResult rootCheck = runSuCommand("id", SU_QUICK_TIMEOUT_SECONDS);
        if (rootCheck.exitCode != 0 || !rootCheck.output.contains("uid=0")) {
            return new ActionResult(false, "Root access unavailable or denied.");
        }

        File stageDir = new File(appContext.getCacheDir(), MODULE_ID + "_bak_stage");
        deleteRecursive(stageDir);
        if (!stageDir.mkdirs()) {
            return new ActionResult(false, "Failed to create backup staging directory.");
        }
        try {
            return createBackupInternalSync(stageDir, appContext.getPackageName());
        } catch (IOException e) {
            return new ActionResult(false, "Backup creation failed: " + e.getMessage());
        } finally {
            deleteRecursive(stageDir);
        }
    }

    @NonNull
    private ActionResult createBackupInternalSync(@NonNull File stageDir, @NonNull String packageName) throws IOException {
        File metaFile = new File(stageDir, "backup_meta.txt");
        File restoreScriptFile = new File(stageDir, "restore_stock.sh");
        File rescueZipFile = new File(stageDir, "stario_privapp_rescue.zip");

        long nowMs = System.currentTimeMillis();
        String metaContent = "backup_time_ms=" + nowMs + "\n"
                + "backup_date=$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo " + nowMs + ")\n"
                + "package=" + packageName + "\n"
                + "meta=" + getExpectedModuleMeta() + "\n";
        writeStringFile(metaFile, metaContent);
        writeStringFile(restoreScriptFile, buildRestoreStockScript());
        writeBytesFile(rescueZipFile, buildRescueZipBytes());

        StringBuilder cmd = new StringBuilder();
        cmd.append("mkdir -p ").append(BACKUP_DIR).append(" && ");
        // Snapshot any existing installed module before modifying it
        cmd.append("if [ -d ").append(MODULE_DIR).append(" ] && ( [ -d ").append(MODULE_DIR)
                .append("/system ] || [ -d ").append(MODULE_DIR).append("/.system_disabled ] ); then ")
                .append("rm -rf ").append(BACKUP_PREV_MODULE_DIR).append("_tmp && ")
                .append("cp -af ").append(MODULE_DIR).append(" ").append(BACKUP_PREV_MODULE_DIR).append("_tmp && ")
                .append("rm -f ").append(BACKUP_PREV_MODULE_DIR).append("_tmp/disable ")
                .append(BACKUP_PREV_MODULE_DIR).append("_tmp/remove ")
                .append(BACKUP_PREV_MODULE_DIR).append("_tmp/.auto_disabled && ")
                .append("echo 0 > ").append(BACKUP_PREV_MODULE_DIR).append("_tmp/.boot_attempts && ")
                .append("if [ -d ").append(BACKUP_PREV_MODULE_DIR).append("_tmp/.system_disabled ] && [ ! -d ")
                .append(BACKUP_PREV_MODULE_DIR).append("_tmp/system ]; then ")
                .append("mv ").append(BACKUP_PREV_MODULE_DIR).append("_tmp/.system_disabled ")
                .append(BACKUP_PREV_MODULE_DIR).append("_tmp/system; fi && ")
                .append("rm -rf ").append(BACKUP_PREV_MODULE_DIR).append(" && ")
                .append("mv ").append(BACKUP_PREV_MODULE_DIR).append("_tmp ").append(BACKUP_PREV_MODULE_DIR).append("; fi && ");
        cmd.append("cat > ").append(BACKUP_META_PATH).append(" <<'EOF'\n")
                .append("backup_time_ms=").append(nowMs).append("\n")
                .append("package=").append(packageName).append("\n")
                .append("meta=").append(getExpectedModuleMeta()).append("\n")
                .append("EOF\n");
        cmd.append("echo \"backup_date=$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo ").append(nowMs)
                .append(")\" >> ").append(BACKUP_META_PATH).append(" && ");
        cmd.append("cp -f ").append(quoteShellArg(restoreScriptFile.getAbsolutePath())).append(" ")
                .append(BACKUP_RESTORE_SCRIPT_PATH).append(" && ");
        cmd.append("cp -f ").append(quoteShellArg(rescueZipFile.getAbsolutePath())).append(" ")
                .append(BACKUP_RESCUE_ZIP_PATH).append(" && ");
        cmd.append("chmod 0755 ").append(BACKUP_DIR).append(" ").append(BACKUP_RESTORE_SCRIPT_PATH).append(" && ");
        cmd.append("chmod 0644 ").append(BACKUP_META_PATH).append(" ").append(BACKUP_RESCUE_ZIP_PATH).append(" && sync");

        CommandResult res = runSuCommand(cmd.toString(), SU_IO_TIMEOUT_SECONDS);
        if (res.exitCode != 0) {
            return new ActionResult(false, res.output.isEmpty() ? "su backup error" : res.output.trim());
        }
        return new ActionResult(true, "Backup & recovery rescue kit saved in " + BACKUP_DIR);
    }

    public void restoreBackupAsync(boolean restorePreviousModule, @NonNull Callback<ActionResult> callback) {
        executor.execute(() -> {
            ActionResult result = restoreBackupSync(restorePreviousModule);
            cachedStatus = queryStatusSync();
            UiUtils.post(() -> callback.onResult(result));
        });
    }

    @NonNull
    private ActionResult restoreBackupSync(boolean restorePreviousModule) {
        CommandResult rootCheck = runSuCommand("id", SU_QUICK_TIMEOUT_SECONDS);
        if (rootCheck.exitCode != 0 || !rootCheck.output.contains("uid=0")) {
            return new ActionResult(false, "Root access unavailable or denied.");
        }

        if (restorePreviousModule) {
            String cmd = "if [ ! -d " + BACKUP_PREV_MODULE_DIR + " ]; then echo NO_PREV; exit 3; fi; "
                    + "rm -rf " + MODULE_STAGE_DIR + " && "
                    + "cp -af " + BACKUP_PREV_MODULE_DIR + " " + MODULE_STAGE_DIR + " && "
                    + "rm -rf " + MODULE_DIR + " && "
                    + "mv " + MODULE_STAGE_DIR + " " + MODULE_DIR + " && sync";
            CommandResult res = runSuCommand(cmd, SU_IO_TIMEOUT_SECONDS);
            if (res.exitCode == 3 || res.output.contains("NO_PREV")) {
                return new ActionResult(false, "No previous module snapshot found in backup.");
            }
            if (res.exitCode != 0) {
                return new ActionResult(false, "Rollback failed: " + res.output.trim());
            }
            return new ActionResult(true, "Previous module snapshot restored. Reboot to apply.");
        }

        // Full restore to stock (remove module cleanly)
        boolean mounted = isInstalledAsPrivApp() || hasRemoteTransitionPermission();
        String cmd = "rm -rf " + MODULES_BASE_DIR + "_update/" + MODULE_ID + " " + MODULE_STAGE_DIR + "; "
                + (mounted
                ? "if [ -d " + MODULE_DIR + " ]; then touch " + MODULE_DIR + "/remove; fi"
                : "rm -rf " + MODULE_DIR)
                + "; sync";
        CommandResult res = runSuCommand(cmd, SU_IO_TIMEOUT_SECONDS);
        if (res.exitCode != 0) {
            return new ActionResult(false, "Stock restore failed: " + res.output.trim());
        }
        return new ActionResult(true, mounted
                ? "Stock restore scheduled (module marked for removal). Reboot to complete."
                : "Module removed and stock state restored.");
    }

    public void exportRescueZipToUriAsync(@NonNull Uri destinationUri, @NonNull Callback<ActionResult> callback) {
        executor.execute(() -> {
            ActionResult result;
            try {
                byte[] zipBytes = buildRescueZipBytes();
                try (OutputStream os = appContext.getContentResolver().openOutputStream(destinationUri)) {
                    if (os == null) {
                        throw new IOException("Unable to open destination file.");
                    }
                    os.write(zipBytes);
                    os.flush();
                }
                result = new ActionResult(true, "Recovery rescue ZIP exported.");
            } catch (Exception e) {
                result = new ActionResult(false, "Export failed: " + e.getMessage());
            }
            ActionResult finalResult = result;
            UiUtils.post(() -> callback.onResult(finalResult));
        });
    }

    public void uninstallSystemizeModuleAsync(@NonNull Callback<ActionResult> callback) {
        executor.execute(() -> {
            ActionResult result = uninstallSystemizeModuleSync();
            cachedStatus = queryStatusSync();
            UiUtils.post(() -> callback.onResult(result));
        });
    }

    @NonNull
    private ActionResult uninstallSystemizeModuleSync() {
        CommandResult rootCheck = runSuCommand("id", SU_QUICK_TIMEOUT_SECONDS);
        if (rootCheck.exitCode != 0 || !rootCheck.output.contains("uid=0")) {
            return new ActionResult(false, "Root access unavailable or denied.");
        }

        boolean mounted = isInstalledAsPrivApp() || hasRemoteTransitionPermission();
        String cmd = (mounted
                ? "if [ -d " + MODULE_DIR + " ]; then touch " + MODULE_DIR + "/remove; fi"
                : "rm -rf " + MODULE_DIR)
                + "; rm -rf " + MODULE_STAGE_DIR;

        CommandResult res = runSuCommand(cmd, SU_QUICK_TIMEOUT_SECONDS);
        if (res.exitCode != 0) {
            return new ActionResult(false, "Failed to remove module: " + res.output.trim());
        }

        return new ActionResult(true, mounted
                ? "Module marked for removal. Reboot to complete uninstall."
                : "Systemize module removed.");
    }

    public void setDefaultLauncherAsync(@NonNull Callback<ActionResult> callback) {
        executor.execute(() -> {
            String pkg = appContext.getPackageName();
            String cmd = "cmd role add-role-holder --user 0 android.app.role.HOME " + quoteShellArg(pkg)
                    + " || cmd package set-home-activity " + quoteShellArg(pkg + "/.activities.launcher.Launcher");
            CommandResult res = runSuCommand(cmd, SU_QUICK_TIMEOUT_SECONDS);
            ActionResult result = res.exitCode == 0
                    ? new ActionResult(true, "Set as default HOME launcher.")
                    : new ActionResult(false, res.output.isEmpty() ? "Failed to set HOME role." : res.output.trim());
            UiUtils.post(() -> callback.onResult(result));
        });
    }

    public void grantNotificationListenerAsync(@NonNull Callback<ActionResult> callback) {
        executor.execute(() -> {
            String component = appContext.getPackageName() + "/com.stario.launcher.services.NotificationService";
            CommandResult res = runSuCommand("cmd notification allow_listener " + quoteShellArg(component),
                    SU_QUICK_TIMEOUT_SECONDS);
            ActionResult result = res.exitCode == 0
                    ? new ActionResult(true, "Notification listener permission granted.")
                    : new ActionResult(false, res.output.isEmpty() ? "Failed to allow listener." : res.output.trim());
            UiUtils.post(() -> callback.onResult(result));
        });
    }

    @SuppressLint("SdCardPath")
    public void clearPackageCacheAsync(@NonNull String packageName, long userId,
                                       @Nullable Callback<ActionResult> callback) {
        if (!SAFE_PACKAGE_PATTERN.matcher(packageName).matches() || userId < 0) {
            if (callback != null) {
                UiUtils.post(() -> callback.onResult(new ActionResult(false, "Invalid package.")));
            }
            return;
        }
        executor.execute(() -> {
            String uidStr = String.valueOf(userId);
            String pkgArg = quoteShellArg(packageName);
            String cmd = "rm -rf /data/user/" + uidStr + "/" + pkgArg + "/cache/* "
                    + "/data/user/" + uidStr + "/" + pkgArg + "/code_cache/* "
                    + "/storage/emulated/" + uidStr + "/Android/data/" + pkgArg + "/cache/* 2>/dev/null || true";
            CommandResult res = runSuCommand(cmd, SU_QUICK_TIMEOUT_SECONDS);
            if (callback != null) {
                ActionResult out = res.exitCode == 0
                        ? new ActionResult(true, "Cleared cache for " + packageName)
                        : new ActionResult(false, res.output);
                UiUtils.post(() -> callback.onResult(out));
            }
        });
    }

    @NonNull
    private Set<String> collectExtraPrivilegedPermissions(@NonNull String packageName) {
        Set<String> denyList = new LinkedHashSet<>();
        try {
            PackageManager pm = appContext.getPackageManager();
            PackageInfo pkgInfo = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS);
            if (pkgInfo.requestedPermissions == null) {
                return denyList;
            }
            for (String perm : pkgInfo.requestedPermissions) {
                if (perm == null || PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS.equals(perm)) {
                    continue;
                }
                try {
                    PermissionInfo info = pm.getPermissionInfo(perm, 0);
                    boolean isPrivileged = (info.getProtectionFlags() & PermissionInfo.PROTECTION_FLAG_PRIVILEGED) != 0;
                    if (isPrivileged) {
                        denyList.add(perm);
                    }
                } catch (PackageManager.NameNotFoundException exception) {
                    // The permission is declared by the app but unknown to this system image.
                    Log.w(TAG, "collectExtraPrivilegedPermissions: unknown permission " + perm, exception);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "collectExtraPrivilegedPermissions warning", t);
        }
        return denyList;
    }

    @VisibleForTesting
    @NonNull
    public static String buildPrivAppPermissionsXml(@NonNull String packageName,
                                                    @Nullable Set<String> denyPrivilegedPermissions) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        sb.append("<permissions>\n");
        sb.append("    <privapp-permissions package=\"").append(escapeXmlAttr(packageName)).append("\">\n");
        sb.append("        <permission name=\"").append(PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS).append("\"/>\n");
        if (denyPrivilegedPermissions != null) {
            for (String perm : denyPrivilegedPermissions) {
                if (perm != null && !perm.isEmpty()
                        && !PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS.equals(perm)) {
                    sb.append("        <deny-permission name=\"").append(escapeXmlAttr(perm)).append("\"/>\n");
                }
            }
        }
        sb.append("    </privapp-permissions>\n");
        sb.append("</permissions>\n");
        return sb.toString();
    }

    private static String escapeXmlAttr(@NonNull String value) {
        return value.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    @VisibleForTesting
    @NonNull
    public static String buildPostFsDataScript() {
        return "#!/system/bin/sh\n"
                + "MODDIR=\"${0%/*}\"\n"
                + "BACKUP_DIR=\"" + BACKUP_DIR + "\"\n"
                + "LOG_FILE=\"$BACKUP_DIR/recovery.log\"\n\n"
                + "log_event() {\n"
                + "    mkdir -p \"$BACKUP_DIR\" 2>/dev/null || true\n"
                + "    echo \"$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo boot): $1\" >> \"$LOG_FILE\" 2>/dev/null || true\n"
                + "}\n\n"
                + "disable_module() {\n"
                + "    reason=\"$1\"\n"
                + "    touch \"$MODDIR/disable\" 2>/dev/null || true\n"
                + "    echo \"$reason\" > \"$MODDIR/.auto_disabled\" 2>/dev/null || true\n"
                + "    if [ -d \"$MODDIR/system\" ] && [ ! -d \"$MODDIR/.system_disabled\" ]; then\n"
                + "        mv \"$MODDIR/system\" \"$MODDIR/.system_disabled\" 2>/dev/null || rm -rf \"$MODDIR/system\" 2>/dev/null || true\n"
                + "    fi\n"
                + "    log_event \"AUTO-DISABLED: $reason\"\n"
                + "    sync\n"
                + "}\n\n"
                + "if [ -f \"$MODDIR/remove\" ] || [ -f \"$MODDIR/disable\" ]; then\n"
                + "    exit 0\n"
                + "fi\n\n"
                + "if [ -f \"$BACKUP_DIR/.force_disable\" ]; then\n"
                + "    disable_module \"manual force_disable marker present\"\n"
                + "    exit 0\n"
                + "fi\n\n"
                + "SAFE_MODE=\"$(getprop persist.sys.safemode 2>/dev/null)\"\n"
                + "RO_SAFE_MODE=\"$(getprop ro.sys.safemode 2>/dev/null)\"\n"
                + "if [ \"$SAFE_MODE\" = \"1\" ] || [ \"$RO_SAFE_MODE\" = \"1\" ]; then\n"
                + "    disable_module \"Android Safe Mode active\"\n"
                + "    exit 0\n"
                + "fi\n\n"
                + "HAS_APK=0\n"
                + "for f in \"$MODDIR\"/system/priv-app/Stario/*.apk; do\n"
                + "    if [ -s \"$f\" ]; then\n"
                + "        HAS_APK=1\n"
                + "        break\n"
                + "    fi\n"
                + "done\n"
                + "HAS_XML=0\n"
                + "for x in \"$MODDIR\"/system/etc/permissions/privapp-permissions-*.xml; do\n"
                + "    if [ -s \"$x\" ]; then\n"
                + "        HAS_XML=1\n"
                + "        break\n"
                + "    fi\n"
                + "done\n"
                + "if [ \"$HAS_APK\" -ne 1 ] || [ \"$HAS_XML\" -ne 1 ]; then\n"
                + "    disable_module \"missing or empty APK/XML payload\"\n"
                + "    exit 0\n"
                + "fi\n\n"
                + "ATTEMPTS=0\n"
                + "if [ -f \"$MODDIR/.boot_attempts\" ]; then\n"
                + "    RAW=\"$(cat \"$MODDIR/.boot_attempts\" 2>/dev/null)\"\n"
                + "    case \"$RAW\" in\n"
                + "        ''|*[!0-9]*) ATTEMPTS=0 ;;\n"
                + "        *) ATTEMPTS=\"$RAW\" ;;\n"
                + "    esac\n"
                + "fi\n\n"
                + "NEXT_ATTEMPTS=$((ATTEMPTS + 1))\n"
                + "if [ \"$NEXT_ATTEMPTS\" -ge 2 ]; then\n"
                + "    disable_module \"bootloop guard triggered after $ATTEMPTS incomplete boot(s)\"\n"
                + "    exit 0\n"
                + "fi\n\n"
                + "echo \"$NEXT_ATTEMPTS\" > \"$MODDIR/.boot_attempts\" 2>/dev/null || true\n"
                + "sync\n";
    }

    @VisibleForTesting
    @NonNull
    public static String buildServiceWatchdogScript() {
        return "#!/system/bin/sh\n"
                + "MODDIR=\"${0%/*}\"\n"
                + "BACKUP_DIR=\"" + BACKUP_DIR + "\"\n"
                + "LOG_FILE=\"$BACKUP_DIR/recovery.log\"\n\n"
                + "(\n"
                + "    i=0\n"
                + "    while [ \"$i\" -lt 90 ]; do\n"
                + "        if [ \"$(getprop sys.boot_completed 2>/dev/null)\" = \"1\" ]; then\n"
                + "            echo \"0\" > \"$MODDIR/.boot_attempts\" 2>/dev/null || true\n"
                + "            date '+%Y-%m-%d %H:%M:%S' > \"$MODDIR/.last_healthy_boot\" 2>/dev/null || true\n"
                + "            sync\n"
                + "            exit 0\n"
                + "        fi\n"
                + "        sleep 2\n"
                + "        i=$((i + 1))\n"
                + "    done\n\n"
                + "    touch \"$MODDIR/disable\" 2>/dev/null || true\n"
                + "    echo \"boot_completed timeout (180s)\" > \"$MODDIR/.auto_disabled\" 2>/dev/null || true\n"
                + "    if [ -d \"$MODDIR/system\" ] && [ ! -d \"$MODDIR/.system_disabled\" ]; then\n"
                + "        mv \"$MODDIR/system\" \"$MODDIR/.system_disabled\" 2>/dev/null || true\n"
                + "    fi\n"
                + "    mkdir -p \"$BACKUP_DIR\" 2>/dev/null || true\n"
                + "    echo \"$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo boot): AUTO-DISABLED: boot_completed timeout\" >> \"$LOG_FILE\" 2>/dev/null || true\n"
                + "    sync\n"
                + ") &\n";
    }

    @NonNull
    private static String buildUninstallScript() {
        return "#!/system/bin/sh\n"
                + "rm -rf " + MODULE_STAGE_DIR + " 2>/dev/null || true\n";
    }

    @VisibleForTesting
    @NonNull
    public static String buildRestoreStockScript() {
        return "#!/system/bin/sh\n"
                + "# Stario Privileged Module Disaster Recovery Script\n"
                + "# Run from TWRP/Recovery terminal or adb root shell: sh " + BACKUP_RESTORE_SCRIPT_PATH + "\n"
                + "# Pass --rollback to restore the previous module snapshot instead of removing.\n"
                + "set -u\n"
                + "MOD_DIR=\"" + MODULE_DIR + "\"\n"
                + "MOD_UPD=\"" + MODULES_BASE_DIR + "_update/" + MODULE_ID + "\"\n"
                + "PREV_DIR=\"" + BACKUP_PREV_MODULE_DIR + "\"\n"
                + "if [ \"${1:-}\" = \"--rollback\" ] && [ -d \"$PREV_DIR\" ]; then\n"
                + "    rm -rf \"$MOD_DIR\" \"$MOD_UPD\"\n"
                + "    cp -af \"$PREV_DIR\" \"$MOD_DIR\"\n"
                + "    echo \"Restored previous module snapshot to $MOD_DIR\"\n"
                + "else\n"
                + "    rm -rf \"$MOD_DIR\" \"$MOD_UPD\" \"" + MODULE_STAGE_DIR + "\"\n"
                + "    echo \"Removed Stario module cleanly. Stock boot restored.\"\n"
                + "fi\n"
                + "sync\n";
    }

    @VisibleForTesting
    @NonNull
    public static byte[] buildRescueZipBytes() throws IOException {
        String updateBinary = "#!/sbin/sh\n"
                + "OUTFD=\"$2\"\n"
                + "ui_print() {\n"
                + "    if [ -n \"$OUTFD\" ]; then\n"
                + "        echo \"ui_print $1\" >&\"$OUTFD\"\n"
                + "        echo \"ui_print\" >&\"$OUTFD\"\n"
                + "    else\n"
                + "        echo \"$1\"\n"
                + "    fi\n"
                + "}\n"
                + "ui_print \"Stario Privileged Mode Rescue\"\n"
                + "mount /data 2>/dev/null || true\n"
                + "rm -rf " + MODULE_DIR + " " + MODULES_BASE_DIR + "_update/" + MODULE_ID + " " + MODULE_STAGE_DIR + "\n"
                + "sync\n"
                + "ui_print \"Removed " + MODULE_ID + " module cleanly. You may reboot now.\"\n"
                + "exit 0\n";

        String updaterScript = "# Dummy script; handled by update-binary\n";

        ByteArrayOutputStream baos = new ByteArrayOutputStream(2048);
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("META-INF/com/google/android/update-binary"));
            zos.write(updateBinary.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("META-INF/com/google/android/updater-script"));
            zos.write(updaterScript.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private String getExpectedModuleMeta() {
        try {
            PackageInfo info = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0);
            return appContext.getPackageName() + ":" + info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return appContext.getPackageName() + ":0";
        }
    }

    private CommandResult runSuCommand(@NonNull String command, long timeoutSeconds) {
        Process process = null;
        Thread readerThread = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();

            final Process activeProcess = process;
            final StringBuilder output = new StringBuilder();
            readerThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(activeProcess.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        output.append(line).append('\n');
                    }
                } catch (IOException exception) {
                    Log.w(TAG, "runSuCommand: failed reading su output", exception);
                }
            }, "Stario-RootRead");
            readerThread.start();

            boolean completed = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!completed) {
                process.destroyForcibly();
                readerThread.join(300);
                return new CommandResult(-1, "Timed out waiting for su.");
            }
            readerThread.join(1000);
            return new CommandResult(process.exitValue(), output.toString());
        } catch (IOException e) {
            return new CommandResult(-1, e.getMessage() != null ? e.getMessage() : "su not found");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CommandResult(-1, "Interrupted");
        } finally {
            if (process != null) {
                try {
                    process.destroy();
                } catch (Throwable exception) {
                    Log.w(TAG, "runSuCommand: failed destroying process", exception);
                }
            }
        }
    }

    private static void writeStringFile(File file, String content) throws IOException {
        writeBytesFile(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeBytesFile(File file, byte[] bytes) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
        }
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static String quoteShellArg(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static final class CommandResult {
        final int exitCode;
        final String output;

        CommandResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output != null ? output : "";
        }
    }
}
