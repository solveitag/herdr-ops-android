# Release notes

## 0.1.25 (build 42, beta)

- Workspace dashboard and group/filter agents by workspace.
- Searchable any/all Linear label selection, PR filters and three saved local filter views.
- Optional background notification categories and public feedback links.
- Improved bridge diagnostics and an optional Windows sign-in task for the independently supervised trusted-device bridge. The task does not start SSH, Core, providers or agents.
- Existing opt-in request-bound approvals and read-only terminal preview remain; general terminal input is not included in the public beta.
- Build 42 passed Android and bridge CI, CodeQL and signing verification. The signed APK was installed and connected, and the public bridge source passed a read-only live inventory and provider freshness check.

## 0.1.19 (build 35, beta)

- Distinguish refused, interrupted and timed-out connections, trust rejection and snapshot failures. Show a read-only listener check; use fresh HTTP channels for dashboard reads.
- Preserve existing revocable phone trust and bounded foreground reconnect. Paired Android pilot recovered after SSH forwarding interruption and an owned desktop bridge supervisor restart. Host reboot and the full new saved-history/structured-report native workflows remain separate checks.

## 0.1.18 (build 34, development milestone included in 0.1.19)

- Opt-in read-only current-ticket decision requests, progress and handoffs. Agent assertions are not verified outcomes or native approval requests.

## 0.1.17 (build 33, development milestone included in 0.1.19)

- View optional locally retained desktop activity through the authenticated bridge. Desktop controls retention; the phone cannot write or clear history.

## 0.1.16 (build 32, beta)

- Explicit current-ticket reporting and matching scoped Linear titles, with prompt-bound report expiry.
