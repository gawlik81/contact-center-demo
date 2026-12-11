---
name: project_be339_sessions_review
description: BE-339 (up to 3 bot sessions per call) review 2026-12-11, 3.5/5; open race/stale-request findings to re-check
metadata:
  type: project
---

BE-339 review (uncommitted, feature/tenant-voicebot-config), findings in CR-BACKEND.md.

Open (re-check when fixed): staleRequest returns <Hangup/> in the window before markResumed (RESUMED_TTL 2 min); escalate re-check of isSuperseded missing before redirectCall; `elevenlabs:poc:call:{callSid}` pointer is written only on successful register-call, so failed attempts do not supersede older sessions; session 0 post-call merges into newest VOICEBOT stage; replay of resumed TwiML may contain a one-shot <Connect><Stream>; escalate exit -> VOICEBOT restarts bot (recommend botReentryNeedsInput for ESCALATE); findTranscriptionContent loads all rows.

**Why:** these are the same "late request steers current session" class the ticket targets.
**How to apply:** in follow-up reviews check each item against the code before trusting this note.
