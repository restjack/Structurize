package com.ldtteam.structurize.storage;

import org.junit.Test;

import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * A player's blueprint is stored in the folder of the pack it names, inside the player's own folder.
 */
public class BlueprintUploadPathTest
{
    private static final Path FOLDER = Path.of(".", "blueprints", "clients", "player");

    @Test
    public void storesInsideThePack()
    {
        assertEquals(FOLDER.resolve("My Pack 1.0/scans/house.blueprint"), get("My Pack 1.0", "scans/house.blueprint"));
        assertEquals(FOLDER.resolve("Some_Player/shapes/cube/minecraft_stone/minecraft_dirt/1x1x1x1_f.blueprint"),
            get("Some_Player", "shapes/cube/minecraft_stone/minecraft_dirt/1x1x1x1_f.blueprint"));
        assertEquals(FOLDER.resolve("pack/a.blueprint"), get("pack", "a.blueprint"));
    }

    @Test
    public void refusesPackIdsThatAreNoFolderName()
    {
        for (final String pack : new String[] {"", " ", ".", "..", "../other", "a/b", "a\\b", "/tmp", "a/../../b", "a\0b"})
        {
            assertNull(pack, get(pack, "a.blueprint"));
        }
    }

    @Test
    public void refusesPathsOutsideThePack()
    {
        for (final String path : new String[] {null, "", "/tmp/a.blueprint", "../a.blueprint", "x/../../a.blueprint", "pack.json", "a.blueprint/../pack.json", "a\0.blueprint"})
        {
            assertNull(path, get("pack", path));
        }
    }

    private static Path get(final String pack, final String path)
    {
        return BlueprintPlacementHandling.getUploadPath(FOLDER, pack, path);
    }
}
