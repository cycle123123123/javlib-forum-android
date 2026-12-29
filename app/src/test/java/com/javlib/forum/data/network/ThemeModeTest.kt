package com.javlib.forum.data.network

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeModeTest {

    @Test
    fun resolvesExplicitStoredKeysCaseInsensitively() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.resolve("system", true, true))
        assertEquals(ThemeMode.LIGHT, ThemeMode.resolve("LIGHT", true, true))
        assertEquals(ThemeMode.DARK, ThemeMode.resolve("Dark", false, false))
    }

    @Test
    fun fallsBackToLegacyDarkModeWhenThemeModeMissing() {
        assertEquals(ThemeMode.DARK, ThemeMode.resolve(null, true, true))
        assertEquals(ThemeMode.LIGHT, ThemeMode.resolve(null, true, false))
        assertEquals(ThemeMode.DARK, ThemeMode.resolve("unknown", true, true))
    }

    @Test
    fun defaultsToSystemOnFreshInstall() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.resolve(null, false, false))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.resolve("", false, true))
    }
}
