# Automatic assignment reporting (optional)

## Approval-free reporting for explicit assignments

At the beginning of a controlling prompt, use a single assignment declaration on its first nonblank line, followed by the task:

```text
Assignment: ENG-101
Inspect the disposable workspace Git status. Do not change files.
```

Use the actual scoped ticket ID (uppercase), `Assignment: none` for explicitly unassigned work, or `Assignment: unknown` when the assignment is deliberately unknown. Repeat the exact header on each new prompt, including follow-ups. A reviewed, opted-in UserPromptSubmit hook directly reports that declaration to its own live local Core terminal before the agent performs the task. No agent shell command or per-ticket escalation is required for the header. Invalid or unknown declarations leave the assignment unknown; untagged prompts invalidate the previous marker and retain the existing optional helper workflow. Never infer a ticket from an identifier buried in prose, an example, quoted output, a terminal title or a branch. Claude Code multiline paste may wrap a declaration in a pasted-content marker. In native testing, manually typing the exact first-line declaration worked; do not rely on an embedded declaration. To add the task, type the header first, then use your CLI's multiline editor to keep the task in the same prompt. Repeat the header for each new prompt.

This is the existing v2 logical-prompt protocol, not a new bridge wire schema. Native turn increments during tool calls and approvals do not invalidate a report. The marker is bound to a digest of the session ID, a fresh random prompt ID, the native reported app and an eight-hour lease. The hook writes only its own prompt-marker label and an exact validated ticket-or-none assignment label; it never executes model tool commands, edits permissions or approvals, changes Linear, reads transcripts, logs prompt text, persists raw session IDs, or writes files or labels for other terminals. The same-user Core socket and native app must match. Hook code must be reviewed and explicitly trusted in each new disposable session. The existing self-report helper remains available for a real assignment inside an untagged or changed task, subject to normal tool permissions. If the hook fails before rotating a marker, an earlier observation can remain until expiry. The report is task metadata, not proof of task success or process liveness.

Desktop v0.3.9 also observes exact unique live background terminal reports when they have no attached agent pane. They appear in the agent rail, ticket coverage and status counts, but do not get native focus, rename, owner-tracking or attention-open actions. Desktop history excludes those observations without a stable pane identity. No new terminal or layout is created automatically. Native Core may expose fewer records on older runtimes; if so, only verified reports appear. Android v0.1.16 requires its corresponding bridge for this reporting. Upgrade the APK and bridge together; no new pairing is normally required when updating an existing trusted installation.

## Isolated native acceptance

Clone the reviewed public desktop or Android release to the example hooks_repo location (or replace it with your verified checkout path), then use a fresh disposable workspace, outside every running agent's checkout. Do not overwrite live configs. For example:

```bash
hooks_repo="$HOME/code/engineering-ops-reviewed"
test_workspace="$HOME/code/eng-ops-report-test"
mkdir "$test_workspace" &&
mkdir "$test_workspace/.codex" "$test_workspace/.claude" &&
python3 "$hooks_repo/scripts/assignment_hook_config.py" --agent codex --output "$test_workspace/.codex/hooks.json" &&
python3 "$hooks_repo/scripts/assignment_hook_config.py" --agent claude-code --output "$test_workspace/.claude/settings.local.json"
```

Review both generated configurations and approve the new hook via the CLI's normal trust UI. The generator refuses existing paths and preserves unrelated hooks and settings from an optional existing JSON input. Do not change global hook configuration or permission policies. Start fresh disposable Herdr terminals, not the original agents. The local Unix terminal ID and owned socket must be inherited by hooks and agent tools; scope is validated when supplied by Core. If hc is absent from the hook PATH, set ENG_OPS_HC_BIN to the absolute path of the installed native hc binary in the disposable launch environment. Set HC_SOCKET to the identical inherited HC_TERMINAL_SOCKET. Never use a different socket, shared daemon that loses the terminal environment, or approval bypasses.

For the tested Codex CLI with documented foreground mode:

```bash
cd "$HOME/code/eng-ops-report-test"
ENG_OPS_ASSIGNMENT_REPORTING=codex codex --no-daemon
# In a separate disposable Herdr terminal:
ENG_OPS_ASSIGNMENT_REPORTING=claude-code claude
```

1. In a disposable Codex session, type a first-line assignment header followed by a read-only task. Confirm the marker and report match through native tool turns, without the agent calling the helper or asking for an assignment command approval. Verify desktop shows the background agent, ticket and cache title.
2. Repeat the same header on a follow-up; switch to another explicit ticket; report none; test invalid and unknown headers. Confirm each new prompt has a new marker and stale prior reports never qualify as current.
3. Test an untagged prompt: no automatic ticket must be guessed. Any optional helper uses ordinary CLI approval rules. No helper should run for an ambiguous explicit header.
4. Repeat with a fresh disposable Claude Code session. Review hook trust via the normal CLI workflow. Test a regular permission request independently; the reporting hook never authorizes it.
5. Use the compatible bridge only in a separately approved service maintenance window. Verify the Android card displays the correct scoped title and identifier. Keep existing agents, trust and settings unchanged. Exit only disposable sessions normally.

Never use raw hc label, pilot-hc label, a guessed context or the legacy manual helper as a fallback. A read/write/read sequence is not atomic: concurrent changes cannot be made current under the wrong marker but can lead to an unconfirmed report. Validate native compatibility with your installed Core and CLI versions; the Windows/WSL pilot verified explicit assignment changes and clearing on both apps using disposable sessions.
