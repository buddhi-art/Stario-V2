package com.stario.launcher.apps.home;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HomeWorkspaceManagerTest {
    @Test
    public void serializeAndParseItems_roundTripsAppsAndFolders() {
        List<HomeWorkspaceManager.HomeItem> input = new ArrayList<>();
        input.add(HomeWorkspaceManager.HomeItem.forApp(
                new HomeWorkspaceManager.AppRef("com.example.browser", 0L)));
        input.add(HomeWorkspaceManager.HomeItem.forFolder("Work", Arrays.asList(
                new HomeWorkspaceManager.AppRef("com.example.mail", 0L),
                new HomeWorkspaceManager.AppRef("com.example.notes", 10L)
        )));

        String json = HomeWorkspaceManager.serializeItems(input);
        List<HomeWorkspaceManager.HomeItem> parsed = HomeWorkspaceManager.parseItemsJson(json);

        assertEquals(2, parsed.size());
        assertEquals(HomeWorkspaceManager.TYPE_APP, parsed.get(0).type);
        assertNotNull(parsed.get(0).app);
        assertEquals("com.example.browser", parsed.get(0).app.packageName);

        assertEquals(HomeWorkspaceManager.TYPE_FOLDER, parsed.get(1).type);
        assertEquals("Work", parsed.get(1).title);
        assertEquals(2, parsed.get(1).folderApps.size());
        assertEquals(10L, parsed.get(1).folderApps.get(1).profileSerial);
    }

    @Test
    public void mergeLocked_createsFolderFromAppsAndAppendsToFolder() {
        List<HomeWorkspaceManager.HomeItem> items = new ArrayList<>();
        items.add(HomeWorkspaceManager.HomeItem.forApp(new HomeWorkspaceManager.AppRef("com.app.a", 0L)));
        items.add(HomeWorkspaceManager.HomeItem.forApp(new HomeWorkspaceManager.AppRef("com.app.b", 0L)));
        items.add(HomeWorkspaceManager.HomeItem.forApp(new HomeWorkspaceManager.AppRef("com.app.c", 0L)));

        // Merging item 0 into item 1 creates a new folder
        assertTrue(HomeWorkspaceManager.mergeLocked(items, 0, 1, "Folder"));
        assertEquals(2, items.size());
        assertEquals(HomeWorkspaceManager.TYPE_FOLDER, items.get(0).type);
        assertEquals(2, items.get(0).folderApps.size());

        // Merging app at index 1 into folder at index 0 appends cleanly
        assertTrue(HomeWorkspaceManager.mergeLocked(items, 1, 0, "Folder"));
        assertEquals(1, items.size());
        assertEquals(3, items.get(0).folderApps.size());

        // Invalid indices are rejected safely
        assertFalse(HomeWorkspaceManager.mergeLocked(items, 0, 0, "Folder"));
    }
}
