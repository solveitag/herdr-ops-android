# Saved desktop activity on Android

The desktop is the only history writer. In Desktop Activity, the owner may
enable one, seven or thirty days of local retention (up to 500 observations).
The compatible trusted-device bridge reads the existing fixed history file
and projects only validated records that match the exact active integration
scope, retention and schema. This is an authenticated read-only snapshot
addition, not a new endpoint or phone-side database. No terminal output,
credentials, native terminal identities or approval payloads are returned.

On Android, Activity distinguishes session observations from **Saved on
desktop**. Both sections use the source, project and search filters.
Archived rows have no terminal or approval actions. Matching stable Linear
and GitHub observations within twenty seconds are shown only once across
the two sections; agent names are not stable identities, so Core events
may overlap. Saved activity is hidden until the connection is verified.
An old bridge, disabled retention, malformed or scope-mismatched history
does not prevent the normal live dashboard.

Use desktop retention controls to clear or disable saved history; the phone
cannot change them. The local desktop history is plaintext and may include
scoped ticket IDs, project names, PR numbers and explicit agent names.
Nothing is written by Android or the bridge to the desktop history file.
This is observed activity, not evidence of task success or an audit log.

## Native acceptance (separate maintenance window)

1. Verify activity is unchanged with desktop history disabled and with an
   older bridge.
2. With owner-approved desktop retention enabled, generate harmless
   disposable observations. Confirm the phone shows their original observed
   times and filters without offering historical agent actions.
3. Confirm saved observations reappear after an ordinary phone reconnect.
   Confirm disabling or clearing desktop history removes saved observations
   after the next verified snapshot.
4. Confirm malformed, expired and mismatched scoped history is excluded.
   Check live agent reporting, alerts and trust still work.

Do not restart running agents, change pairing, or change service permissions.
