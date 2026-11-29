package com.ssethhyy.journey.data

import com.ssethhyy.journey.data.backup.BackupCodec
import com.ssethhyy.journey.data.foryou.ForYouLayout
import com.ssethhyy.journey.data.repository.FavouriteStop
import com.ssethhyy.journey.data.repository.PlaceIcon
import com.ssethhyy.journey.data.repository.SavedPlace
import com.ssethhyy.journey.data.update.GitHubRelease
import com.ssethhyy.journey.data.weather.WeatherProvider
import com.ssethhyy.journey.shortcuts.AppShortcuts
import com.ssethhyy.journey.shortcuts.ShortcutAction
import com.ssethhyy.journey.ui.screens.welcome.WelcomeLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The welcome screens' timing, the app icon's shortcuts and the backup file. */
class WelcomeShortcutsBackupTest {
    @Test
    fun welcomeOnlyOnARealFirstLaunchAndWhatsNewOncePerVersion() {
        assertTrue(WelcomeLogic.showWelcome(done = false, hasData = false))
        assertFalse("someone updating already has things set up", WelcomeLogic.showWelcome(done = false, hasData = true))
        assertFalse(WelcomeLogic.showWelcome(done = true, hasData = false))
        assertTrue(WelcomeLogic.showWhatsNew(done = true, seenVersion = "1.2.0", currentVersion = "2.0.0"))
        assertFalse(WelcomeLogic.showWhatsNew(done = true, seenVersion = "2.0.0", currentVersion = "2.0.0"))
        assertFalse("not on top of the welcome screens", WelcomeLogic.showWhatsNew(done = false, seenVersion = "", currentVersion = "2.0.0"))
    }

    @Test
    fun whatsNewUsesThisVersionsReleaseNotes() {
        val releases = listOf(GitHubRelease("v2.0.0", body = "  Big update  "), GitHubRelease("v1.2.0", body = "Older"))
        assertEquals("Big update", WelcomeLogic.notesFor(releases, "2.0.0"))
        assertNull("a personal build has no release", WelcomeLogic.notesFor(releases, "2.0.1-dev"))
    }

    private val home = SavedPlace("h", "Home", latitude = -37.8, longitude = 145.0, icon = PlaceIcon.HOME)
    private val work = SavedPlace("w", "Work", latitude = -37.81, longitude = 144.96, icon = PlaceIcon.WORK)
    private fun fav(id: Int, nickname: String? = null, placed: Boolean = true) =
        FavouriteStop(stopId = id, routeType = 0, name = "Stop $id", latitude = if (placed) -37.8 else 0.0, longitude = if (placed) 145.0 else 0.0, nickname = nickname)

    @Test
    fun shortcutsPutHomeAndWorkFirstThenFavouritesThenNearbyAndSearch() {
        val specs = AppShortcuts.specs(listOf(work, home), listOf(fav(1, "Gym"), fav(2)), max = 5)
        assertEquals(listOf("plan_home", "plan_work", "stop_0_1", "nearby", "search"), specs.map { it.id })
        assertEquals("Gym", specs[2].label)
        assertEquals(ShortcutAction.PlanTo("h"), specs[0].action)
    }

    @Test
    fun withoutPlacesFavouritesFillTheRoomAndUnplaceableStopsAreLeftOut() {
        val specs = AppShortcuts.specs(emptyList(), listOf(fav(1, placed = false), fav(2), fav(3)), max = 4)
        assertEquals(listOf("stop_0_2", "stop_0_3", "nearby", "search"), specs.map { it.id })
    }

    @Test
    fun backupKeepsEveryTypeAndLeavesKeysOut() {
        val stores = mapOf(
            "journey_settings" to mapOf<String, Any>(
                "theme_mode" to "DARK", "haptics" to true, "nearby_radius" to 1000, "since" to 12345678901L,
                "scale" to 1.5f, "ratio" to 0.25, "modes" to setOf("TRAM", "TRAIN"),
                "ptv_api_key" to "secret", "mapbox_token" to "pk.secret",
            ),
        )
        val file = BackupCodec.encode(stores, appVersion = "2.0.0", exportedAtMillis = 1L)
        assertFalse("keys never reach the file", file.contains("secret"))
        val back = BackupCodec.decode(file)["journey_settings"]!!
        assertEquals("DARK", back["theme_mode"])
        assertEquals(true, back["haptics"])
        assertEquals(1000, back["nearby_radius"])
        assertEquals(12345678901L, back["since"])
        assertEquals(1.5f, back["scale"])
        assertEquals(0.25, back["ratio"])
        assertEquals(setOf("TRAIN", "TRAM"), back["modes"])
        assertFalse(back.containsKey("ptv_api_key"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aFileThatIsntABackupIsRefused() {
        BackupCodec.decode("""{"favourites": []}""")
    }

    @Test
    fun yourOwnWeatherKeysStayOnThePhone() {
        val layout = ForYouLayout().let { it.copy(greeting = it.greeting.copy(keys = mapOf(WeatherProvider.entries.last() to "mine"))) }
        val stripped = BackupCodec.layoutWithoutKeys(ForYouLayout.encode(layout))
        assertFalse(stripped.contains("mine"))
        val restored = BackupCodec.layoutKeepingKeys(stripped, current = ForYouLayout.encode(layout))
        assertEquals(layout.greeting.keys, ForYouLayout.decode(restored)!!.greeting.keys)
    }
}
