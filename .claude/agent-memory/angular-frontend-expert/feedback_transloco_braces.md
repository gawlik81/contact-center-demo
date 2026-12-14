---
name: transloco-literal-braces
description: Literal {{name}} shown to the user must be a component constant, not part of a translation string
metadata:
  type: feedback
---

Text like `{{bot_<key>}}` must not sit in `public/i18n/*.json`.

**Why:** Transloco treats double braces as its own interpolation and blanks them.

**How to apply:** keep the literal in a TS constant and render it in a `<code>` next to the translated lead-in (IVR editor, FE-197).
