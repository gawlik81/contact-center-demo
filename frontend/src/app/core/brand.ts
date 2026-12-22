/**
 * Single source for the product name shown in the UI.
 *
 * Brand decision (2026-12-22): the product is KMNContactCenter by KMNSoftware, sharing the "<"
 * mark of the KMN family. The design system lives in DESIGN.md. Import this constant wherever
 * the name is rendered; do not hardcode it in templates.
 *
 * - `name` is the product name in the app header (design system style `name`, next to the tile).
 * - `fullName` is the one-word brand name used for the document title, logo accessible name
 *   and the login screen.
 * - `vendor` is the caption under the product name.
 */
export const BRAND = {
  name: 'Contact Center',
  fullName: 'KMNContactCenter',
  vendor: 'KMN Software',
} as const;
