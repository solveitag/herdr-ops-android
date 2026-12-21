# Recent activity

Recent activity observes changes in verified current samples of agent status, reported attention, ticket state, PR state and review/check signals, and pending approval presence. An initial sample establishes a baseline. A missing, ambiguous, stale or unavailable source cannot establish a transition; disappearance never proves completion or approval.

The mobile client displays up to 80 recent reduced observations. The optional host flag `--enable-activity-events` enables a bounded, read-only in-memory Core stream and supervises recovery with new baselines. If the stream cannot be verified, snapshot observations remain available. Changes between samples and while disconnected can be missed. Observation time is not necessarily the provider event time. Mobile history is session-only and is not a complete audit log.

Current context may include an exactly matched ticket/project, current title and related PRs. No terminal output, prompt, credentials or command text is stored in history. Historical records cannot authorize actions or open stale approval requests. Changes in scope or pairing clear previous observations. Persistent shared history is not included in this version.
