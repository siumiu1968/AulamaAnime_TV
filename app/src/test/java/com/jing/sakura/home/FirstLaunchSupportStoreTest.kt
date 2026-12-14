package com.jing.sakura.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirstLaunchSupportStoreTest {
    @Test fun newInstallStartsWithLanguageSelection() {
        assertEquals(SupportAudience.NewInstall, pendingSupportAudience(false, false, 1000, 1000))
    }

    @Test fun existingInstallsSkipLanguageEvenOnImmediateUpdate() {
        assertEquals(SupportAudience.Upgrade, pendingSupportAudience(false, false, 1000, 1001))
        assertEquals(SupportAudience.Upgrade, pendingSupportAudience(false, false, 1000, 90000))
    }

    @Test fun legacyDismissalDoesNotHideTheNewStarPage() {
        assertEquals(SupportAudience.Upgrade, pendingSupportAudience(false, true, 1000, 90000))
        assertEquals(SupportAudience.Upgrade, pendingSupportAudience(false, true, 1000, 1000))
    }

    @Test fun dismissedStarDoesNotReturnOnRestartOrAnotherUpgrade() {
        for (legacy in listOf(true, false)) {
            assertNull(pendingSupportAudience(true, legacy, 1000, 1000))
            assertNull(pendingSupportAudience(true, legacy, 1000, 90000))
        }
    }

    @Test fun missingPackageTimesCannotTriggerSetup() {
        assertNull(pendingSupportAudience(false, false, 0, 0))
        assertNull(pendingSupportAudience(false, false, 1000, 0))
    }
}
