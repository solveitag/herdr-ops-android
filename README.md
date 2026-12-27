# Engineering Ops for Herdr, Android

**[v0.1.25 (build 42), public beta](https://github.com/solveitag/herdr-ops-android/releases/tag/v0.1.25)** | Source-available | Android companion to [Engineering Ops for Herdr](https://github.com/solveitag/herdr-ops-desktop)

Monitor engineering work on your phone while your coding agents run on your own desktop. The app connects through a local Python bridge and an authenticated SSH tunnel. It is an independent companion, not an official Herdr app, a replacement for the Herdr terminal, or a hosted service.

<p>
  <img src="docs/screenshots/board-v0125.png" alt="Fictional Board overview" width="215">
  <img src="docs/screenshots/agents-v0125.png" alt="Fictional workspace-grouped Agents view" width="215">
  <img src="docs/screenshots/attention.png" alt="Fictional Attention Center" width="215">
</p>

*Fictional screenshot-style illustrations: Board and Agents show v0.1.25 filters and workspace grouping; Attention shows an earlier design. These are not native captures or acceptance evidence.*

## Features

- Home overview, Daily digest, Project dashboard, Linear board, agent roster, pull requests and Alerts.
- Today and Last 7 days delivery totals, current ticket flow, and current-state attention metrics.
- Revocable trusted-phone pairing and automatic session renewal after reconnecting the SSH tunnel.
- Optional generic Android background notifications, read-only current agent terminal preview and request-bound command approval.
- Optional observed activity feed while the bridge is running. With explicit desktop retention enabled, view [saved desktop activity](docs/SAVED_DESKTOP_HISTORY.md) read-only; Android does not write retained history.
- [Structured decision requests, progress and handoffs](docs/STRUCTURED_REPORTS.md) scoped to current tickets. Reports are agent assertions, not verified task completion or native approvals.
- [Connection diagnostics](docs/trusted-connection.md#remote-connection-diagnostics) distinguish transport, trust and snapshot failures, with a read-only listener check and fresh dashboard HTTP forwarding channels. Trusted pairing can recover without another enrollment.
- Light and dark themes, searchable multi-label filters (any/all), PR filters, workspace dashboard and grouped agent roster.
- Three locally saved filter views, optional notification categories, public feedback links and offline Help & setup.
- Current agent ticket and scoped Linear title update from the [optional Codex and Claude Code reporting hooks](docs/CURRENT_TICKET_REPORTING.md). Historical or unconfirmed assignments are explicitly labeled, not treated as current.

The default setup is read-only. Approval and terminal-preview capabilities require separate explicit host opt-ins. The app never writes to Linear or GitHub, sends terminal keyboard input or agent prompts, or deploys software.

## Start here

1. [Download the signed v0.1.25 build 42 APK](https://github.com/solveitag/herdr-ops-android/releases/download/v0.1.25/engineering-ops-mobile-0.1.25-build42.apk) or visit the [release page with verification files](https://github.com/solveitag/herdr-ops-android/releases/tag/v0.1.25). Use matching APK and bridge versions; source changes and unsigned CI builds do not themselves publish a signed APK. Verify its checksum and signing certificate; [installation and upgrades](docs/signing-and-upgrades.md).
2. Install and open the app on Android 8.0 (API 26) or later. Start with the built-in fictional demo, which works without a desktop connection.
3. Set up [Engineering Ops on Herdr desktop](https://github.com/solveitag/herdr-ops-desktop) with your own integration scope.
4. Follow [Connection setup](docs/trusted-connection.md) to run the bridge, establish the SSH forward and pair your phone.

**Desktop compatibility:** Use Desktop v0.4.6 with the v0.1.25 APK (build 42) and bridge for the current feature set. Earlier versions may support the standalone bridge and assignment reporting; new report or saved-history fields can be unavailable. The optional combined service console requires a desktop checkout with scripts/services.py. Use exactly one bridge owner. Desktop can observe an independently managed bridge without starting or stopping it. Stop only the existing owned integration services when no approval is pending, point the service setup at the updated bridge checkout, and restart the integration services. Do not stop Herdr or its agents.

Prefer the tested Windows/WSL and Android setup. Other host environments depend on local Herdr Core compatibility and have not received the same native testing. The development pilot with build 41 passed connection and filter checks and restored the bridge after a host reboot. The exact public build 42 passed Android CI and CodeQL; the signed APK was verified, installed and connected. The public bridge code confirmed current Core and provider data without replacing the running bridge. General terminal input is not included; terminal preview remains read-only. Missing dates or provider metadata remain unavailable rather than becoming zero. Do not treat activity observations as verified task outcomes.

## Build from source

Use JDK 17, Android SDK 35, Gradle 8.11.1 and Python 3.10 or newer.

```bash
python3 -m unittest discover -s tests -v
gradle :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

The build produces an unsigned APK for development. Do not install it as an update to the official signed release. Public CI performs tests, lint and assembly without signing credentials. Releases are signed separately by the maintainer.

## Documentation

- [Connection setup and troubleshooting](docs/trusted-connection.md)
- [App installation and APK verification](docs/signing-and-upgrades.md)
- [Architecture and data boundaries](docs/architecture.md)
- [Optional current assignment reporting](docs/CURRENT_TICKET_REPORTING.md)
- [Daily digest and Project dashboard](docs/reporting.md)
- [Recent activity](docs/activity-contract.md)
- [Saved desktop activity](docs/SAVED_DESKTOP_HISTORY.md)
- [Structured agent reports](docs/STRUCTURED_REPORTS.md)
- [Attention Center](docs/attention-contract.md)
- [Illustrated walkthrough](docs/visual-guide.md)
- [Security reporting](SECURITY.md)

## License and contributions

Distributed under the Apache License 2.0 with the Commons Clause License Condition 1.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for the actual terms. This is source-available software, not an OSI-approved open-source license. Herdr is a separate project; no Herdr executable or built-in mod is bundled.

Suggestions and contributions are welcome; please read [CONTRIBUTING.md](CONTRIBUTING.md). Do not post credentials, private tickets, terminal output or real customer data in issues or pull requests.
