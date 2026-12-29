package com.jing.sakura.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirstLaunchSupportStoreTest {
    @Test fun newInstallStartsWithLanguageSelection() {
        assertEquals(SetupOrigin.NewInstall, setupOrigin(1000, 1000, null, false, false))
        assertEquals(SupportAudience.NewInstall, SetupOrigin.NewInstall.audience)
    }

    @Test fun legacyUpdatesDoNotDependOnAnUpdaterReceipt() {
        for (build in listOf(1021, 1048, 1050, null)) {
            assertEquals(SetupOrigin.LegacyUpgrade, setupOrigin(1000, 1001, build, false, true))
        }
        assertEquals(SetupOrigin.LegacyUpgrade, setupOrigin(1000, 90000, 1050, false, false))
        assertEquals(SupportAudience.Upgrade, SetupOrigin.LegacyUpgrade.audience)
    }

    @Test fun fourBuildsSkipSetupEvenIfTheWelcomeWasInterrupted() {
        for (build in listOf(1051, 1052, 1053, 1054)) for (legacy in listOf(false, true)) {
            assertEquals(SetupOrigin.Returning, setupOrigin(1000, 1001, build, false, legacy))
        }
        assertNull(SetupOrigin.Returning.audience)
    }

    @Test fun externalUpgradeWithFourMarkersTakesPrecedenceOverTheOldNotice() {
        for (legacy in listOf(false, true)) {
            assertEquals(SetupOrigin.Returning, setupOrigin(1000, 90000, null, true, legacy))
        }
    }

    @Test fun unmarkedExternalUpgradesGetANonBlockingHintOnly() {
        assertEquals(SetupOrigin.UnknownUpgrade, setupOrigin(1000, 1001, null, false, false))
        assertNull(SetupOrigin.UnknownUpgrade.audience)
    }

    @Test fun missingPackageTimesCannotTriggerSetup() {
        assertNull(setupOrigin(0, 0, null, false, false))
        assertNull(setupOrigin(1000, 0, null, false, false))
    }
}
