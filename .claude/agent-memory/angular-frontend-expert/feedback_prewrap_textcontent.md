---
name: prewrap-use-textcontent
description: For white-space pre-wrap user content bind [textContent]; Prettier moves interpolation onto own lines and adds spaces
metadata:
  type: feedback
---

Render `white-space: pre-wrap` content with `[textContent]`, not `{{ }}` inside the element.

**Why:** Prettier reformats long elements so `{{ value }}` sits on its own line, and the rendered text gets a leading and trailing space (caught by a FE-191 test, 2026-12-08).

**How to apply:** transcripts, notes, bot summaries; assert exact `textContent` (no `trim()`) in the test.
