package com.cleanlr.ui

import com.cleanlr.ui.theme.AppAccentTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileDrawerRouteTest {

    @Test
    fun allDrawerTopicsMapToExpectedSubRoutes() {
        assertEquals(ProfileSubRoute.Account, ProfileSubRoute.fromDrawerTopic("Account"))
        assertEquals(ProfileSubRoute.PremiumFeatures, ProfileSubRoute.fromDrawerTopic("Premium Features"))
        assertEquals(ProfileSubRoute.EarlyAccess, ProfileSubRoute.fromDrawerTopic("Early access"))
        assertEquals(ProfileSubRoute.Preferences, ProfileSubRoute.fromDrawerTopic("Preferences"))
        assertEquals(ProfileSubRoute.WhatsNew, ProfileSubRoute.fromDrawerTopic("What's New"))
        assertEquals(ProfileSubRoute.About, ProfileSubRoute.fromDrawerTopic("About StudioRAW"))
        assertEquals(ProfileSubRoute.About, ProfileSubRoute.fromDrawerTopic("About Lightroom"))
        assertEquals(ProfileSubRoute.LocalStorage, ProfileSubRoute.fromDrawerTopic("Local storage"))
        assertEquals(ProfileSubRoute.HelpSupport, ProfileSubRoute.fromDrawerTopic("Help & Support"))
        assertEquals(ProfileSubRoute.Notifications, ProfileSubRoute.fromDrawerTopic("Notifications"))
        assertNull(ProfileSubRoute.fromDrawerTopic("Rate StudioRAW"))
    }

    @Test
    fun dualAccentThemesPreserveTealAndBlueKeys() {
        assertEquals(AppAccentTheme.TEAL, AppAccentTheme.fromKey("teal"))
        assertEquals(AppAccentTheme.LIGHTROOM_BLUE, AppAccentTheme.fromKey("blue"))
        assertEquals(AppAccentTheme.TEAL, AppAccentTheme.fromKey("unknown"))
    }
}
