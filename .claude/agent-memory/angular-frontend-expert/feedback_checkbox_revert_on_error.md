---
name: checkbox-revert-on-error
description: Native checkbox with (change) + async call must be reverted by hand on error (OnPush [checked] will not re-render); error toast comes ONLY from the global interceptor
metadata:
  type: feedback
---

A native `<input type=checkbox [checked]="model" (change)="act(item, $event)">` flips its DOM state on click. If the HTTP call fails and the model is unchanged, Angular does not rewrite the DOM. Pass `$event` (required param) and set `input.checked = item.enabled` in the error branch (plugins-page `toggleEnabled`, 2026-11-28).

**Why:** browser test showed toggle ON while label said disabled after a 500.
**How to apply:** the global `errorHandlerInterceptor` already toasts 4xx `detail`/`message`, 5xx, 403; 401 is handled by auth. So the component must NOT toast on error for such calls and the service must NOT set `SKIP_ERROR_TOAST` (owner decision: one mechanism). `SKIP_ERROR_TOAST` only when the caller renders the error inline (uploadJar 409). Test with real interceptor via `provideHttpClient(withInterceptors([...]))` + HttpTestingController. Hide native inputs with full visually-hidden pattern inside `position: relative` and give the track `:focus-visible` outline.
