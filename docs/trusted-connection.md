# Connect your Android phone

The app connects to your own desktop. It does not use a central account or cloud relay. Only use an authenticated SSH local forward to the trusted bridge host; keep both endpoints on loopback. Never open the bridge port to a public or LAN listener.

## Prerequisites

- Android 8.0 or newer and the official signed APK.
- Herdr desktop with its existing Core runtime and the [Engineering Ops desktop integration](https://github.com/solveitag/herdr-ops-desktop) configured for your projects.
- Python 3.10 or newer and Git on the bridge host. Windows with WSL is the tested host setup.
- An existing authenticated SSH connection from your phone to your bridge host (for example, Termius). Verify the SSH host key. You must already be able to reach that host; this project does not set up SSH, firewall rules or router forwarding.

## 1. Try the fictional demo

Open the installed app. The disconnected demo has no external data or actions. Optionally test the forwarded bridge with fictional data:

```bash
git clone https://github.com/solveitag/herdr-ops-android.git herdr-ops-mobile
cd herdr-ops-mobile
bash bridge/run-supervised.sh --demo
```

In a separate terminal in that checkout, use `python3 bridge/pairing.py enroll --demo`. Demo pairing is separate from live pairing. Stop the demo before using your live bridge.

## 2. Run the bridge

Use the standalone supervised bridge below alongside the desktop's existing provider workers, or the reviewed [desktop v0.4.6 service console](https://github.com/solveitag/herdr-ops-desktop/blob/main/docs/SERVICES.md), optionally started in a dedicated tmux session in Linux/WSL. Use only one bridge owner. Desktop can observe the independent supervised bridge without managing it. Before PC shutdown, finish agent work and handle pending approvals on the desktop; stop only the service processes you intentionally started.

On Windows with WSL, use the same checkout and your actual Windows Herdr home:

```bash
bash bridge/run-supervised.sh \
  --home /mnt/c/Users/YOUR_WINDOWS_USER/.config/herdr-app \
  --windows-core
```

Replace the placeholder with your Windows username. Run as the normal Linux user, not root. The bridge listens on 127.0.0.1:18765 by default. The script supervises the bridge with bounded restart backoff. Keep it running. On a Linux-native Herdr host use the actual app home and omit `--windows-core`; native Linux compatibility is not independently verified.

Start with the read-only defaults. Add `--enable-activity-events` for the optional bounded Core event stream, `--enable-terminal-view` for current-screen terminal previews, or `--enable-approvals` for the separate request-bound interactive Bash hook. Only enable optional features you understand and need. The hook is not a generic native Herdr approval API or arbitrary command endpoint. When no request is pending, stop the supervisor with Ctrl+C in its own terminal.

## 3. Forward locally and pair

In your SSH client's local forwarding settings, configure:

| Setting | Value |
|---|---|
| Local bind address (phone) | 127.0.0.1 |
| Local port (phone) | 18765 |
| Remote destination | 127.0.0.1 |
| Remote port | 18765 |
| SSH host | Your trusted bridge host |

Keep the authenticated forward active. The app uses HTTP over phone loopback; SSH protects traffic to the host. The app does not use arbitrary remote URLs.

In a second host terminal in the checkout:

```bash
python3 bridge/pairing.py enroll
```

Go to Connection settings in the Android app, enter the local port, keep **Remember this phone** checked, enter the one-time code, and tap **Pair phone**. The code expires after ten minutes and is consumed on successful enrollment. Do not share it. There is one trusted live phone per bridge owner plus a separate demo record. Successful enrollment of a replacement phone replaces previous trust.

## 4. Reconnect

Keep the computer awake, Herdr available, and the bridge running. Restore the authenticated SSH forward and open the app. The saved trust should renew sessions without another enrollment. Live / Partial sync means the connection works but some sources may be stale.

```bash
python3 bridge/pairing.py status
pgrep -af 'bridge/(supervise|server)\.py'
curl -sS --max-time 5 -o /dev/null -w 'HTTP %{http_code}\n' http://127.0.0.1:18765/v1/snapshot
```

HTTP 401 without credentials is expected in trusted mode. If the phone browser cannot reach that same loopback URL while the forward is active, check SSH and forwarding. Pairing codes, trust records, terminal output and approval payloads must never be included in support requests.

For a lost or replaced phone, revoke host trust:

```bash
python3 bridge/pairing.py revoke
```

Forget on the phone only clears local trust. Revocation invalidates all active sessions. Android process restart normally preserves trusted pairing, but uninstalling, clearing data, different signing identity or resetting the Keystore requires enrollment again.

## Remote connection diagnostics

Connection status distinguishes a phone loopback refusal, interrupted
transport, timeout, unsupported response, authenticated snapshot failure and
trust rejection. A socket error cannot identify an SSH tunnel or desktop
listener with certainty. If Termius reports connected, use the read-only
listener check shown in the app from an SSH/WSL terminal; substitute the real
destination port if it differs from the phone's local port. For the default
same-port forward:

```bash
ss -ltn 'sport = :18765'
```

No LISTEN row means no listener was observed on that port. A listener alone
does not prove bridge identity; the authenticated snapshot is the actual
connection test. Keep trusted pairing for transport failures. The app
continues bounded automatic read retries while foregrounded. The existing
standalone supervised bridge or newer desktop owner-started tmux console can
recover service failures without starting or stopping coding agents; use
only one host startup method. A machine reboot still requires the owner to
restore the original reviewed Core/SSH startup, provider workers and tunnel. An optional bridge-only sign-in task is described below. No new credential storage or automatic approval retry is introduced.

## Optional command approvals

The opt-in hook works with interactive Codex or Claude Code Bash permission requests on CLI versions that support the PermissionRequest hook. It does not approve arbitrary commands or existing terminal prompts. Keep your current CLI permission and sandbox policies. Begin in a disposable interactive session, not a production agent.

Restart the supervised bridge with the additional `--enable-approvals` flag. The private local Unix socket is not forwarded. Merge the following example into the existing hook configuration, preserving existing entries. Substitute the absolute checkout path. For Codex use the active hooks.json configuration and review the hook in /hooks; for Claude Code use the appropriate trusted settings.json and change the app argument to Claude Code (quoted). Follow the CLI's documentation for its configuration format and reload requirements.

```json
{
  "hooks": {
    "PermissionRequest": [
      {
        "matcher": "Bash",
        "hooks": [
          {
            "type": "command",
            "command": "python3 /absolute/path/herdr-ops-mobile/bridge/approval_hook.py --app Codex",
            "timeout": 86400
          }
        ]
      }
    ]
  }
}
```

The requested hook timeout is subject to CLI limits. The bridge holds a decision only while the original hook connection is alive. In Alerts, review the actual request and choose Approve once or Deny. Test both choices using a harmless command in a disposable session. No automatic approval or permission rule is installed. If the hook disconnects or cannot handle the request, the existing CLI permission flow remains in control. Remove only the added hook configuration and omit the flag to disable this capability.

## Optional alerts and startup

Enable background alerts explicitly in Connection settings and allow notifications. Use optional notification preferences for noncritical categories. Native approval and agent attention signals remain available. Keep the tunnel active. The monitor uses a generic notification feed only and does not start automatically on reboot. It may stop when Android closes the service or reaches its background limits; reopen the app and re-enable if desired.

The included Windows sign-in task script is an advanced optional setup. Validate manual supervised operation first. Use your normal Windows account, do not elevate or disable endpoint protection, and never change firewall settings. It does not start Herdr, SSH, or coding agents or wake the computer. Review `bridge/install-logon-task.ps1` before installing a task. Use its WhatIf mode where supported, or configure the reviewed signed Windows wsl.exe action manually in Task Scheduler under the current interactive limited user. If policy or antivirus blocks the script, do not bypass it. Stop an old bridge owner only when safe, check the exact checkout and single loopback listener, and verify authenticated phone connectivity. Preserve existing trusted-device pairing. Task behavior varies by host and WSL lifetime; manual supervision is the recommended first setup.
