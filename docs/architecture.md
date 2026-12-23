# Architecture and data boundaries

```mermaid
flowchart LR
    A[Android Engineering Ops] --> B[Phone loopback]
    B --> C[Authenticated SSH forward]
    C --> D[Host loopback Python bridge]
    D --> E[Herdr Core]
    D --> F[Scoped desktop Linear and GitHub caches]
```

The desktop integration owns provider synchronization. The bridge validates the configured scope and cache freshness, obtains a reduced current Core roster, and serves authenticated snapshots. It does not call Linear or GitHub directly. A cache error remains explicitly unavailable or last-known; no inferred ticket or agent identity is used for an action.

The trusted-device protocol consumes a short-lived local enrollment code and uses nonce-bound HMAC proofs to derive durable, revocable trust. Short-lived API sessions are renewed using device trust, not a saved bearer token. The host trust record is private local storage; Android stores protected credentials with Android Keystore. The authenticated SSH transport remains required for all live data. Never expose the HTTP listener.

Foreground snapshots refresh approximately every ten seconds while connected. Temporary failures retry with bounded backoff and stale indicators. Background notifications are opt-in, use only reduced opaque categories and fingerprints, and require the running tunnel. Notification taps require fresh snapshot verification. The current-screen terminal viewer is separately host-enabled and verified; it cannot send input. The only optional write action is an owner-reviewed allow/deny for a real pending interactive Bash hook connection. It is not retried automatically. No generic terminal relay, provider write, arbitrary file endpoint, cloud sync or telemetry is included.

Live screenshot protection is on by default. Only the user-requested foreground screenshot setting allows ordinary live captures for a session; connection and approval review remain protected. Do not share actual prompt, ticket, terminal or credential content.

Activity uses bounded reduced observations, not a complete audit trail. Bridge Core events are optional and session-only. Closing the desktop or stopping the bridge can cause observation gaps. When the owner opts into desktop retention, the bridge projects bounded, validated [saved desktop history](SAVED_DESKTOP_HISTORY.md) only for the active scope through authenticated snapshots. Neither the bridge nor Android writes that history. Current scoped [structured reports](STRUCTURED_REPORTS.md) are reduced agent assertions; they are not persisted as activity or used to authorize actions.

See [attention rules](attention-contract.md), [recent activity](activity-contract.md), and [reporting rules](reporting.md).

## Current assignment reporting

The bridge accepts only a matching, unexpired local prompt-context report for the exact live agent, or a verified older turn-bound report. Legacy sticky labels are historical. The bridge returns reduced assignment evidence and a scoped cached title, never raw prompt text or the context marker. The optional local prompt hooks write only their own terminal metadata, not provider data or approvals. See [optional reporting](CURRENT_TICKET_REPORTING.md).
