# Engineering Ops Mobile visual guide

The illustrations show the earlier v0.1.6 beta; the v0.1.25 candidate adds workspace grouping, multi-label and PR filters, saved views and feedback. Engineering Ops gives a trusted owner a mobile view of desktop engineering activity and current requests without replacing Herdr.

The images below are **screenshot-style documentation illustrations**, not native Android captures. All content comes from the checked-in fictional demo (Atlas and Horizon, ENG tickets, PR #42 and example agent output). They show the light appearance and approximate native layout. No actual ticket, agent session, terminal, pairing information or customer data is included. Live status, links and actions will differ. See [architecture](architecture.md) for the connection, trust boundaries and data flow.

## 1. Board and agents

<p>
  <img src="screenshots/board-v0125.png" alt="Fictional Board showing a project picker and active ENG-102 ticket" width="300">
  <img src="screenshots/agents.png" alt="Fictional Agents view with a blocked agent, working agent and completed agent below" width="300">
</p>

| View | What to do |
| --- | --- |
| Board | Pick a project or lane. Active is selected by default. Search spans all ticket lanes. An explicitly reported scoped ticket can show the agent working on it. |
| Agents | See agents needing attention first, followed by working, done and idle agents. Working agents show an activity indicator while current. Scroll for additional agents. Tap View terminal for the optional current-screen viewer. |

Demo links are disabled. A live agent's status is independent of the associated Linear ticket status.

## 2. Pull requests and Attention Center

<p>
  <img src="screenshots/pull-requests.png" alt="Fictional pull request 42 with pending CI and review required" width="300">
  <img src="screenshots/attention.png" alt="Fictional Attention Center with an agent approval notice and PR needing review" width="300">
</p>

| View | What to do |
| --- | --- |
| PRs | Filter open PRs by project or search. See checks and review/conflict signals; cached checks are not counted as current alerts. |
| Alerts | Review current requests in priority order. A native command approval, agent attention signal, and PR review are distinct. Tap View details to inspect the selected row. Demo cannot approve or deny anything. |

When some live sources are unavailable, Attention Center warns that other requests may exist. A generic Android alert tap resolves against fresh data; if it cannot identify exactly one current target, the app opens the list instead.

## 3. Details and read-only terminal

<p>
  <img src="screenshots/attention-details.png" alt="Fictional Agent Attention details with View terminal and inactive demo request" width="300">
  <img src="screenshots/terminal.png" alt="Read-only terminal illustration with fictional output and no input controls" width="300">
</p>

Attention details presents the selected current agent or PR and related open pulls when there is a verified matching scoped ticket/project. The read-only terminal view shows only the selected current screen, not input or history. In live mode Open Herdr to interact hands off to the separate Herdr app. A native Bash request instead opens its dedicated protected review dialog.

## Connection settings and operation

Connection settings intentionally has no screenshot in this guide. It remains protected even when live screenshots are enabled.

- Check the installed version and build at the top of Connection settings.
- Connect through your active loopback Termius forward and freshly started desktop bridge.
- Tap the connection indicator for integration-specific status, local last-update times and connection diagnostics. See [remote connection diagnostics](trusted-connection.md#remote-connection-diagnostics).
- See [saved desktop activity](SAVED_DESKTOP_HISTORY.md) and [structured agent reports](STRUCTURED_REPORTS.md) for newer read-only features not shown in these illustrations.
- Opt into background alerts if wanted. Keep the forward active.
- Live screenshots are disabled by default and can only be enabled for the current app session. Do not enable them just to create repository documentation.
- Use Disconnect / demo to return to built-in fictional data when no live monitoring is needed.

Read the [repo setup and testing instructions](../README.md), [bridge architecture](architecture.md), and [screenshot maintenance guidance](screenshots/README.md). Native approval review and notification navigation are covered there without recording protected screens.
