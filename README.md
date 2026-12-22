# Engineering Ops for Herdr, Android

**v0.1.16 (build 32), public beta** | Source-available | Android companion to [Engineering Ops for Herdr](https://github.com/solveitag/herdr-ops-desktop)

Monitor engineering work on your phone while your coding agents run on your own desktop. The app connects through a local Python bridge and an authenticated SSH tunnel. It is an independent companion, not an official Herdr app, a replacement for the Herdr terminal, or a hosted service.

<p>
  <img src="docs/screenshots/board.png" alt="Fictional Board overview" width="215">
  <img src="docs/screenshots/agents-v0116.png" alt="Fictional v0.1.16 Agents view showing current ticket assignments" width="215">
  <img src="docs/screenshots/attention.png" alt="Fictional Attention Center" width="215">
</p>

*Fictional screenshot-style illustrations: the Agents view shows v0.1.16 current assignment reporting, while Board and Attention show earlier designs. These are not native captures of build 32.*

## Features

- Home overview, Daily digest, Project dashboard, Linear board, agent roster, pull requests and Alerts.
- Today and Last 7 days delivery totals, current ticket flow, and current-state attention metrics.
- Revocable trusted-phone pairing and automatic session renewal after reconnecting the SSH tunnel.
- Optional generic Android background notifications, read-only current agent terminal preview and request-bound command approval.
- Optional observed activity feed while the bridge is running. Mobile activity is session-only; it is not a complete or persistent audit log.
- Light and dark themes, project filtering, search, and offline Help & setup.
- Current agent ticket and scoped Linear title update from the [optional Codex and Claude Code reporting hooks](docs/CURRENT_TICKET_REPORTING.md). Historical or unconfirmed assignments are explicitly labeled, not treated as current.

The default setup is read-only. Approval and terminal-preview capabilities require separate explicit host opt-ins. The app never writes to Linear or GitHub, sends agent prompts, or deploys software.

## Start here

1. [Download the signed beta APK from Releases](https://github.com/solveitag/herdr-ops-android/releases). Verify its checksum and signing certificate; [installation and upgrades](docs/signing-and-upgrades.md).
2. Install and open the app on Android 8.0 (API 26) or later. Start with the built-in fictional demo, which works without a desktop connection.
3. Set up [Engineering Ops on Herdr desktop](https://github.com/solveitag/herdr-ops-desktop) with your own integration scope.
4. Follow [Connection setup](docs/trusted-connection.md) to run the bridge, establish the SSH forward and pair your phone.

**Desktop compatibility:** Use Desktop v0.3.9 with the v0.1.16 APK and bridge for current assignment reporting. Earlier desktop releases may support the standalone bridge but cannot show the new assignment reporting. The optional combined service console requires a desktop checkout with scripts/services.py. Never run both bridge startup methods. Stop only the existing owned integration services when no approval is pending, point the service setup at the updated bridge checkout, and restart the integration services. Do not stop Herdr or its agents.

Prefer the tested Windows/WSL and Android setup. Other host environments depend on local Herdr Core compatibility and have not received the same native testing. The public desktop release may be older than the mobile reporting contract; missing dates or provider metadata remain unavailable rather than becoming zero. Do not treat activity observations as verified task outcomes.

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
- [Attention Center](docs/attention-contract.md)
- [Illustrated walkthrough](docs/visual-guide.md)
- [Security reporting](SECURITY.md)

## License and contributions

Distributed under the Apache License 2.0 with the Commons Clause License Condition 1.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for the actual terms. This is source-available software, not an OSI-approved open-source license. Herdr is a separate project; no Herdr executable or built-in mod is bundled.

Suggestions and contributions are welcome; please read [CONTRIBUTING.md](CONTRIBUTING.md). Do not post credentials, private tickets, terminal output or real customer data in issues or pull requests.
