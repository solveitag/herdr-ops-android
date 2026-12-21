package com.solveitag.herdropsmobile

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardBackTest {
    @Test fun overlaysKeepTheirOwnBackBehavior() {
        assertEquals(DashboardBackAction.Overlay, dashboardBackAction(true, true, true, true, false))
    }

    @Test fun activeDecisionPreventsExit() {
        assertEquals(DashboardBackAction.Wait, dashboardBackAction(false, true, false, false, true))
    }

    @Test fun focusedAlertClearsBeforeSearchOrNavigation() {
        assertEquals(DashboardBackAction.ClearFocus, dashboardBackAction(false, false, true, true, false))
    }

    @Test fun backClosesSearchBeforeReturningHome() {
        assertEquals(DashboardBackAction.CloseSearch, dashboardBackAction(false, false, false, true, false))
    }

    @Test fun backFromNonHomePageReturnsHome() {
        assertEquals(DashboardBackAction.Home, dashboardBackAction(false, false, false, false, false))
    }

    @Test fun backFromHomeRequiresExitConfirmation() {
        assertEquals(DashboardBackAction.ConfirmExit, dashboardBackAction(false, false, false, false, true))
    }
}
