package com.stario.launcher.utils;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RootManagerProtectionTest {

    @Test
    public void buildPrivAppPermissionsXml_grantsRemoteTransitionAndDeniesExtraPrivileged() {
        Set<String> extra = new LinkedHashSet<>();
        extra.add("android.permission.PACKAGE_USAGE_STATS");
        extra.add("android.permission.WRITE_SECURE_SETTINGS");

        String xml = RootManager.buildPrivAppPermissionsXml("com.stario.launcher", extra);

        assertTrue(xml.contains("<permission name=\""
                + RootManager.PERMISSION_CONTROL_REMOTE_APP_TRANSITION_ANIMATIONS + "\"/>"));
        assertFalse(xml.contains("<permission name=\"android.permission.PACKAGE_USAGE_STATS\"/>"));
        assertTrue(xml.contains("<deny-permission name=\"android.permission.PACKAGE_USAGE_STATS\"/>"));
        assertTrue(xml.contains("<deny-permission name=\"android.permission.WRITE_SECURE_SETTINGS\"/>"));
    }

    @Test
    public void bootloopWatchdogScripts_coverIntegritySafeModeCounterAndTimeout() {
        String postFs = RootManager.buildPostFsDataScript();
        assertTrue(postFs.contains("persist.sys.safemode"));
        assertTrue(postFs.contains(".boot_attempts"));
        assertTrue(postFs.contains(".system_disabled"));
        assertTrue(postFs.contains("touch \"$MODDIR/disable\""));
        assertTrue(postFs.contains("privapp-permissions-*.xml"));

        String service = RootManager.buildServiceWatchdogScript();
        assertTrue(service.contains("sys.boot_completed"));
        assertTrue(service.contains("echo \"0\" > \"$MODDIR/.boot_attempts\""));
        assertTrue(service.contains(".system_disabled"));

        String restore = RootManager.buildRestoreStockScript();
        assertTrue(restore.contains("--rollback"));
        assertTrue(restore.contains("stario_privapp"));
    }

    @Test
    public void buildRescueZipBytes_containsValidRecoveryUpdaterEntries() throws IOException {
        byte[] zipBytes = RootManager.buildRescueZipBytes();
        assertTrue(zipBytes.length > 0);

        boolean hasUpdateBinary = false;
        boolean hasUpdaterScript = false;
        String binaryContent = "";

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if ("META-INF/com/google/android/update-binary".equals(entry.getName())) {
                    hasUpdateBinary = true;
                    binaryContent = new String(zis.readAllBytes());
                } else if ("META-INF/com/google/android/updater-script".equals(entry.getName())) {
                    hasUpdaterScript = true;
                }
            }
        }

        assertTrue(hasUpdateBinary);
        assertTrue(hasUpdaterScript);
        assertTrue(binaryContent.contains("#!/sbin/sh"));
        assertTrue(binaryContent.contains("/data/adb/modules/stario_privapp"));
    }
}
