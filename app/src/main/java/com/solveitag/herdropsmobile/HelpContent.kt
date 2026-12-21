package com.solveitag.herdropsmobile

internal data class HelpCommand(val label: String, val text: String)
internal data class HelpSection(val heading: String, val summary: String, val parts: List<HelpPart>)
internal data class HelpPart(val text: String, val command: HelpCommand? = null)

internal const val DEFAULT_BRIDGE_PORT = 18765

// Offline, static examples only. No credentials, real machine paths,
// live snapshots or commands sourced from the connected desktop.
internal val helpSections = listOf(
    HelpSection("Connect for the first time", "Desktop bridge, Termius and phone pairing", listOf(
        HelpPart("1. On the Windows PC, open WSL as your usual Linux user. Open your existing Engineering Ops Mobile repository folder (for example, ~/code/herdr-ops-mobile). Leave Herdr running."),
        HelpPart("2. Start the supervised bridge. Replace YOUR_WINDOWS_USER with your Windows account name. The optional flags enable the features you already use. Omit any unwanted feature.",
            HelpCommand("WSL: start bridge", listOf(
                "bash bridge/run-supervised.sh " + "\\",
                "  --home /mnt/c/Users/YOUR_WINDOWS_USER/.config/herdr-app " + "\\",
                "  --windows-core " + "\\",
                "  --enable-approvals " + "\\",
                "  --enable-terminal-view " + "\\",
                "  --enable-activity-events"
            ).joinToString("\n"))),
        HelpPart("Alternative: if you use the Engineering Ops desktop service console, start it from the desktop repository instead of running the standalone bridge above. It can start Linear, GitHub and the existing mobile bridge together. Replace both example paths; use only your configured optional features. Enter read-only provider keys at the hidden prompts on the PC, never on the phone. Do not run both startup methods.",
            HelpCommand("WSL: combined desktop services and bridge", "python3 scripts/services.py --home /mnt/c/Users/YOUR_WINDOWS_USER/.config/herdr-app --bridge-repo /path/to/mobile-checkout --bridge-windows-core --bridge-approvals --bridge-terminal-view --bridge-activity-events start")),
        HelpPart("3. Keep that terminal running. In Termius, start the authenticated SSH local forward. Local address: 127.0.0.1:$DEFAULT_BRIDGE_PORT on the phone. Remote destination: 127.0.0.1:$DEFAULT_BRIDGE_PORT on the bridge host. Verify the SSH host identity."),
        HelpPart("4. Open a second WSL terminal in the same repository. Generate a one-time enrollment code.",
            HelpCommand("WSL: enroll phone", "python3 bridge/pairing.py enroll")),
        HelpPart("5. In Engineering Ops, open Connection settings. Set Local port to $DEFAULT_BRIDGE_PORT (or your actual local forwarding port). There is no URL or HTTPS field. Keep Remember this phone checked, enter the code and tap Pair phone. The code expires after 10 minutes and is consumed by successful enrollment. Do not share it."),
        HelpPart("6. Look for Live in the app and open Connection status to check Herdr Core, Linear and GitHub. Partial sync can mean a source is cached or temporarily unavailable even when the bridge is connected.")
    )),
    HelpSection("Reconnect and restart", "Normal use after the first pairing", listOf(
        HelpPart("Keep the PC awake, Herdr available and the bridge running. Start or reconnect the Termius forward, then open Engineering Ops. A trusted phone should reconnect after a tunnel drop or bridge restart without another code."),
        HelpPart("If the bridge stopped, check for an existing supervisor or server before starting another copy. Run these commands in WSL, not in PowerShell.",
            HelpCommand("WSL: check bridge processes", "pgrep -af 'bridge/(supervise|server)\\.py'")),
        HelpPart("Before shutting down the PC, finish agent work and resolve or cancel pending approvals on the desktop. If using the standalone bridge, press Ctrl+C in its own terminal. If using the combined desktop service console, press Ctrl+C there, or use the matching stop command from a second WSL terminal in the desktop repository. Type STOP and wait for confirmation. If confirmation is unavailable, inspect the original terminal; do not force-close it."),
        HelpPart("Stop command for the newer combined console (desktop repository, same app home and Linux user). No credentials or bridge flags are needed.",
            HelpCommand("WSL: stop combined services", "python3 scripts/services.py --home /mnt/c/Users/YOUR_WINDOWS_USER/.config/herdr-app stop")),
        HelpPart("Restart using the same startup method as before. The supervised standalone bridge also restarts its server child if it exits unexpectedly. Normal shutdown does not revoke device trust."),
        HelpPart("Check whether the host has a trusted phone enrolled. Run from the bridge repository in WSL.",
            HelpCommand("WSL: check pairing", "python3 bridge/pairing.py status")),
        HelpPart("Do not create a new enrollment code just because the tunnel dropped. Re-enroll only if trust was lost, revoked or removed, or a new phone needs to replace the old one."),
        HelpPart("Optional: the standalone bridge supports a separately reviewed owner-installed Windows sign-in task. Do not use it alongside the combined foreground console or reinstall a withdrawn task. See the repository setup guide if using a reviewed independent task, and still restore the Termius forward after a PC or network restart.")
    )),
    HelpSection("Troubleshoot connection", "No connection, pairing errors or partial sync", listOf(
        HelpPart("First check that Termius is connected and forwarding the same local port you entered in Connection settings. The app connects only to the phone's loopback interface; enter the port, not the URL."),
        HelpPart("On the phone, the following address in Chrome should show a pairing-required JSON error from a live trusted bridge. That confirms reachability, not authentication. Use your own port if it differs.",
            HelpCommand("Phone browser: test local forward", "http://127.0.0.1:$DEFAULT_BRIDGE_PORT/v1/snapshot")),
        HelpPart("If the browser cannot reach it, check the SSH connection, local forwarding rule and bridge processes. If it can, check Connection status in the app and tap Retry now. If enrollment fails, note the displayed error phase without including the code."),
        HelpPart("In WSL you can check the local HTTP response without a saved credential. A trusted bridge should return HTTP 401 (pairing required).",
            HelpCommand("WSL: check local bridge", "curl -sS --max-time 5 -o /dev/null -w 'HTTP %{http_code}\\n' http://127.0.0.1:$DEFAULT_BRIDGE_PORT/v1/snapshot")),
        HelpPart("If the app shows last-known data, treat it as stale. Approval and terminal controls require fresh verification. A temporary Linear or GitHub sync failure does not require re-pairing.")
    )),
    HelpSection("How the connection works", "Local networking, device trust and privacy", listOf(
        HelpPart("Engineering Ops → phone loopback → authenticated SSH forward → WSL bridge → Herdr Core and configured integrations."),
        HelpPart("The bridge listens locally, not on the public network. The app uses local HTTP, with the SSH tunnel protecting transport between the phone and host. Do not expose the bridge port to the internet or use an untrusted forward."),
        HelpPart("Pairing stores revocable device trust on the host and protected Android credentials on the phone. Short-lived session tokens renew using that trust. Normal restarts should not require a new enrollment code."),
        HelpPart("Dashboard data is read-only. Command approval is an explicit, host-enabled action for an actual pending request. An uncertain delivery must be checked on the desktop before retrying. Terminal preview is optional and current-screen only."),
        HelpPart("Background alerts are optional and must be enabled by you in Connection settings. Leave the SSH forward active. Closing or force-stopping the app may stop alerts; reopening restores saved trust, not automatic monitoring.")
    )),
    HelpSection("Using the app", "Where to find work, activity and alerts", listOf(
        HelpPart("Home summarizes engineering work, agents, tickets and items needing attention. Recent activity shows observed changes during the current bridge or app session; gaps can be missed."),
        HelpPart("Board shows Linear work by status. Agents shows Herdr Core's roster, activity and linked tickets. PRs shows pull requests and CI status. The Alerts tab prioritizes pending command requests and agent attention."),
        HelpPart("Review the full request before choosing Allow or Deny when the bridge offers a reviewable pending approval. If an agent needs a decision that Engineering Ops cannot handle, open Herdr for that decision."),
        HelpPart("Back closes a detail view or returns to Home. Back from Home asks before closing the app. Your trusted pairing remains saved.")
    )),
    HelpSection("App updates and device trust", "Preserve pairing, replace or revoke a phone", listOf(
        HelpPart("Build 23 introduced permanent private APK signing. After the one-time change from the older debug certificate, install newer signed APKs over the existing app using Android's Update option. Do not uninstall or clear app data for a normal update."),
        HelpPart("If Android refuses an update because signatures differ, stop and verify you have the official private signed artifact. Uninstalling, clearing data or resetting the Android Keystore removes local pairing."),
        HelpPart("Forget on this phone removes local trust, but does not revoke host trust. For a lost or replaced phone, revoke from the bridge repository on the host. This disconnects the trusted phone and invalidates its sessions.",
            HelpCommand("WSL: revoke trusted phone", "python3 bridge/pairing.py revoke")),
        HelpPart("If you intend to connect a different phone, generate a fresh enrollment code using the first-time setup steps. A successful new enrollment replaces the existing trusted phone.")
    ))
)
