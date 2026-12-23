# Opt-in structured agent reports

A main Codex or Claude Code agent with the reviewed current-assignment hook can
explicitly report a decision request, progress update or handoff in its own
terminal. No terminal contents or conversation history are inspected. Reports
are plain text, agent assertions, not verified CI, task completion, native
permission requests, decisions by the owner, or instructions to another agent.

Enable only in a fresh disposable session with the existing assignment reporting
setup and additionally `ENG_OPS_STRUCTURED_REPORTING=1`. The hook supplies the
exact current logical prompt context. Agents must respect normal tool approvals.
Use the same reviewed Python helper and local hc binary for each agent.

The helper reads one JSON object from stdin. Use the exact agent and context
provided by the hook, e.g. `python3 scripts/report_structured.py --agent codex --context CONTEXT --kind decision`.
Accepted payloads (fictional):

- decision: `{"question":"Which export approach?","options":["Background job","Synchronous"],"recommendation":1,"reason":"Large reports may time out."}`
- progress: `{"state":"ready-for-review","summary":"Implemented export validation.","tests":"passed","next":"Independent review needed."}`
- handoff: `{"recipient":"Independent Review","summary":"Export validation implemented.","verification":"Unit tests reported passed.","next":"Review authorization boundaries."}`

Recommendation is a one-based option index. Progress states: working, blocked,
ready-for-review, reported-complete. Tests: passed, failed, not-run, unknown.
Text fields are nonempty printable ASCII (160 characters, options 100,
recipient 80), without angle brackets; use concise summaries. The entire
encoded label is bounded to 1200 characters. Do not include credentials, raw
prompts, output, sensitive findings, customer data, or sensitive paths.
A repeat report replaces that kind for this prompt. Use --clear to withdraw
it. The helper checks the assignment before writing and after writing, never
retries on failure, and never sends instructions to agents.

Desktop Agent reports uses the current selected Linear project and authenticated
Android Agents/Alerts use the selected Linear scope; reports are projected only
for current in-scope ticket IDs and current Linear/Core evidence. Reports do not
alter Linear, GitHub, agent lifecycle, approval state, or native settings. The
desktop and bridge do not write these labels. No phone response, new background
notification content, unattended dispatch, or automatic merge is added.
Report text is not retained in Engineering Ops activity history. A handoff is
a current agent-reported summary, not durable storage or automatic transfer.
Core labels may remain until overwritten; they are never rendered as current
after the logical assignment changes or expires. Clear sensitive mistakes
locally; do not regard labels as private storage.

Native acceptance: use a fresh disposable Codex and Claude session; assign a
fictional or approved test ticket already in the selected scope. Submit each
of the three report types, verify Desktop and Android match, withdraw decision,
change assignment and confirm old reports disappear. Check a stale/unavailable
provider, older bridge, old layouts, real agents staying active, and mobile
reconnect. No sandbox permission changes or global hooks.
