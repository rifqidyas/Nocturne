package dev.spooteer

import dev.spooteer.i18n.AppLanguage
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LangTest {
    private val original = Locale.getDefault()

    @After fun restore() {
        Locale.setDefault(original)
        Lang.apply(AppLanguage.SYSTEM)
    }

    @Test fun forcedLanguages() {
        Lang.apply(AppLanguage.EN)
        assertEquals("Settings", tr("Pengaturan", "Settings"))
        assertEquals("en", Lang.youtubeCode)
        Lang.apply(AppLanguage.ID)
        assertEquals("Pengaturan", tr("Pengaturan", "Settings"))
        assertEquals("id", Lang.youtubeCode)
    }

    @Test fun systemFollowsThePhone() {
        // Android reports Indonesian as the legacy code "in".
        Locale.setDefault(Locale("in", "ID"))
        Lang.apply(AppLanguage.SYSTEM)
        assertEquals("Pengaturan", tr("Pengaturan", "Settings"))
        Locale.setDefault(Locale.US)
        Lang.apply(AppLanguage.SYSTEM)
        assertEquals("Settings", tr("Pengaturan", "Settings"))
    }

    @Test fun unknownSettingFallsBackToSystem() {
        Locale.setDefault(Locale.US)
        Lang.apply("NONSENSE")
        assertEquals("Settings", tr("Pengaturan", "Settings"))
    }
}
