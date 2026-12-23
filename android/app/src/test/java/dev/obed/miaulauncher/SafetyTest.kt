package dev.obed.miaulauncher

import dev.obed.miaulauncher.apk.Updater
import dev.obed.miaulauncher.lock.PatternView
import dev.obed.miaulauncher.settings.Backup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyTest {
    @Test fun backupRejectsPathsOutsideTheApp() {
        assertEquals("files/config.json", Backup.safePath("files/config.json"))
        assertEquals("prefs/miau.xml", Backup.safePath("prefs/miau.xml"))
        assertNull(Backup.safePath("files/../../databases/x"))
        assertNull(Backup.safePath("/data/data/x"))
        assertNull(Backup.safePath("lib/libmiau_core.so"))
        assertNull(Backup.safePath("files//x"))
        assertNull(Backup.safePath("files\\..\\x"))
    }

    @Test fun patternCountsSkippedMiddleDot() {
        assertEquals(1, PatternView.midpoint(0, 2))
        assertEquals(4, PatternView.midpoint(0, 8))
        assertEquals(4, PatternView.midpoint(2, 6))
        assertEquals(4, PatternView.midpoint(1, 7))
        assertEquals(-1, PatternView.midpoint(0, 1))
        assertEquals(-1, PatternView.midpoint(0, 5))
        assertEquals(-1, PatternView.midpoint(1, 3))
    }

    @Test fun updaterComparesVersions() {
        assertTrue(Updater.isNewer("0.6.1", "0.6.0"))
        assertTrue(Updater.isNewer("0.10", "0.9.9"))
        assertTrue(Updater.isNewer("v1.0.0", "0.99"))
        assertFalse(Updater.isNewer("0.6.0", "0.6.0"))
        assertFalse(Updater.isNewer("0.6", "0.6.0"))
        assertFalse(Updater.isNewer("0.5.9", "0.6.0"))
    }

    @Test fun updaterReadsIniAndValidatesRepo() {
        assertEquals(Updater.Config(Updater.DEFAULT_REPO, ""), Updater.parseIni(""))
        assertEquals(Updater.Config("a/b", "ghp_x="), Updater.parseIni("repo = a/b\r\ntoken=ghp_x=\n"))
        assertTrue(Updater.validRepo("mcatdos/Miau.Launcher"))
        assertFalse(Updater.validRepo("mcatdos"))
        assertFalse(Updater.validRepo("a/b/../c"))
    }
}
