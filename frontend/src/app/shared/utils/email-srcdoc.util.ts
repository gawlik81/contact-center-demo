import { SecurityContext } from '@angular/core';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';

export interface EmailSrcdocOptions {
  /**
   * Adds a Content-Security-Policy meta that blocks every remote resource (images, fonts,
   * stylesheets, frames, forms). Only inline styles and data: images remain allowed.
   * Off by default so existing callers keep their exact output.
   */
  blockRemoteResources?: boolean;
  /**
   * Injects `<base target="_blank">` so link clicks open a new window instead of navigating the
   * frame itself. Needs `allow-popups` (never allow-popups-to-escape-sandbox) on the iframe.
   */
  linksInNewTab?: boolean;
  /**
   * Relaxes `img-src` of the blocking policy to `data: https:` (the user asked to see the images of
   * this one message). Every other directive stays. Only meaningful with `blockRemoteResources`.
   */
  allowRemoteImages?: boolean;
}

export function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

const cspMeta = (allowRemoteImages: boolean): string =>
  `<meta http-equiv="Content-Security-Policy" ` +
  `content="default-src 'none'; img-src data:${allowRemoteImages ? ' https:' : ''}; ` +
  `style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">`;
// The image host must not learn which application (and contact) asked for the picture.
const REFERRER_META = '<meta name="referrer" content="no-referrer">';
// base-uri restricts the href of a <base> element; <base target> (no href) is not affected.
const BASE_TARGET = '<base target="_blank">';

/**
 * Builds the HTML document rendered inside a sandboxed e-mail iframe (`[srcdoc]`).
 * The caller is responsible for the sandbox attribute (never allow-scripts) and, when it passes
 * `html`, for the trust level of that markup.
 */
export function buildEmailSrcdoc(
  html: string | null | undefined,
  text: string | null | undefined,
  noContentLabel: string,
  options: EmailSrcdocOptions = {},
): string {
  const content =
    html ||
    (text
      ? `<pre style="white-space:pre-wrap;word-break:break-word">${escapeHtml(text)}</pre>`
      : `<p style="color:#64748b;font-style:italic">${escapeHtml(noContentLabel)}</p>`);
  const csp = options.blockRemoteResources
    ? cspMeta(options.allowRemoteImages === true) + REFERRER_META
    : '';
  const base = options.linksInNewTab ? BASE_TARGET : '';
  return `<!DOCTYPE html><html><head><meta charset="utf-8">${csp}${base}
<style>
  * { box-sizing: border-box; }
  body { margin: 0; padding: 8px 12px; font-family: sans-serif; font-size: 14px; line-height: 1.5; color: #1e293b; word-break: break-word; }
  img { max-width: 100%; height: auto; }
  a { color: #0c54a0; }
  blockquote { border-left: 3px solid #cbd5e1; margin: 0; padding-left: 1em; color: #64748b; }
</style>
</head><body>${content}</body></html>`;
}

/** Attributes that make the browser fetch a picture and survive Angular's sanitizer. */
const IMAGE_URL_ATTRS = [
  ['img', 'src'],
  ['video', 'poster'],
  ['[background]', 'background'],
] as const;

/**
 * The https address a remote picture is loaded from, or null when it is not a remote picture.
 * `http:` and protocol-relative addresses are upgraded, so nothing travels in clear text.
 * Relative addresses give null: inside srcdoc they would resolve against this application.
 */
function toHttpsImageUrl(value: string): string | null {
  const url = value.trim();
  if (/^https:\/\//i.test(url)) return url;
  if (/^http:\/\//i.test(url)) return `https://${url.slice('http://'.length)}`;
  return url.startsWith('//') ? `https:${url}` : null;
}

/** Sanitized e-mail body as an inert DOMParser document: runs no scripts, loads nothing. */
function sanitizedBody(sanitizer: DomSanitizer, html: string): HTMLElement {
  const sanitized = sanitizer.sanitize(SecurityContext.HTML, html) ?? '';
  return new DOMParser().parseFromString(sanitized, 'text/html').body;
}

/** Leaves only https and data: pictures; `srcset` is dropped, so `src` is the single source. */
function restrictImageUrls(body: HTMLElement): void {
  body.querySelectorAll('[srcset]').forEach((el) => {
    el.removeAttribute('srcset');
    el.removeAttribute('sizes');
  });
  for (const [selector, attr] of IMAGE_URL_ATTRS) {
    body.querySelectorAll(selector).forEach((el) => {
      const value = el.getAttribute(attr);
      if (value === null || /^\s*data:/i.test(value)) return;
      const url = toHttpsImageUrl(value);
      if (url === null) el.removeAttribute(attr);
      else el.setAttribute(attr, url);
    });
  }
  body.querySelectorAll('img').forEach((el) => el.setAttribute('referrerpolicy', 'no-referrer'));
}

/** True when showing remote images would actually load something for this body. */
export function hasRemoteEmailImages(
  sanitizer: DomSanitizer,
  html: string | null | undefined,
): boolean {
  if (!html) return false;
  const body = sanitizedBody(sanitizer, html);
  return IMAGE_URL_ATTRS.some(([selector, attr]) =>
    Array.from(body.querySelectorAll(selector)).some(
      (el) => toHttpsImageUrl(el.getAttribute(attr) ?? '') !== null,
    ),
  );
}

/**
 * Builds the srcdoc for UNTRUSTED inbound e-mail HTML, ready to bind to `[srcdoc]` of an iframe
 * with `sandbox="allow-same-origin allow-popups"` (no allow-scripts):
 *  1. the body goes through Angular's HTML sanitizer (scripts, on* handlers, javascript: URLs);
 *  2. every link is forced to `target="_blank"` with `rel="noopener noreferrer nofollow"` (the
 *     sanitizer keeps `target`, so `_self` would navigate the frame itself) - done on an inert
 *     DOMParser document, which neither runs scripts nor loads resources;
 *  3. the document carries a CSP blocking all remote resources (tracking pixels).
 * With `allowRemoteImages` (an explicit, per-message user action, FE-162) `img-src` additionally
 * allows https, and picture addresses are limited to absolute https ones.
 * The result is trusted only because of those three layers plus the sandbox.
 *
 * Sandbox trade-off (decision for the PO): the iframe uses `allow-popups` WITHOUT
 * `allow-popups-to-escape-sandbox`, so a page opened from a link inherits the sandbox and runs
 * without scripts (login pages / SPAs may look broken). Adding the escape flag would give those
 * pages full capabilities, so it is deliberately not set.
 */
export function buildSafeEmailSrcdoc(
  sanitizer: DomSanitizer,
  html: string | null | undefined,
  text: string | null | undefined,
  noContentLabel: string,
  { allowRemoteImages = false }: { allowRemoteImages?: boolean } = {},
): SafeHtml {
  let safeBody: string | null = null;
  if (html) {
    const body = sanitizedBody(sanitizer, html);
    if (allowRemoteImages) restrictImageUrls(body);
    body.querySelectorAll('a, area').forEach((el) => {
      el.setAttribute('target', '_blank');
      el.setAttribute('rel', 'noopener noreferrer nofollow');
    });
    safeBody = body.innerHTML;
  }
  const doc = buildEmailSrcdoc(safeBody, text, noContentLabel, {
    blockRemoteResources: true,
    linksInNewTab: true,
    allowRemoteImages,
  });
  return sanitizer.bypassSecurityTrustHtml(doc);
}
