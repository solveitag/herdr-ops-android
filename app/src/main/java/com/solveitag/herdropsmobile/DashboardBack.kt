package com.solveitag.herdropsmobile

internal enum class DashboardBackAction { Overlay, Wait, ClearFocus, CloseSearch, Home, ConfirmExit }

// The terminal viewer and modal dialogs already own their Back events.
// A review in flight must never be interrupted by an exit prompt.
internal fun dashboardBackAction(
    overlayHandlesBack: Boolean,
    decisionBusy: Boolean,
    hasFocus: Boolean,
    searching: Boolean,
    onHome: Boolean
): DashboardBackAction = when {
    overlayHandlesBack -> DashboardBackAction.Overlay
    decisionBusy -> DashboardBackAction.Wait
    hasFocus -> DashboardBackAction.ClearFocus
    searching -> DashboardBackAction.CloseSearch
    !onHome -> DashboardBackAction.Home
    else -> DashboardBackAction.ConfirmExit
}
