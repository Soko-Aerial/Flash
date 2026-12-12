# M6-5 console screenshots (2026-12-09)

**How they were made:** the real console files from `feature/master-server` (M6-5, before commit), served by
`tools/console-shots/stub-server.mjs` with **fake data**, captured in Chrome 158 headless through the DevTools protocol at exact
viewports. They show layout only. No hub, master, database or mail server ran.

| File | Page |
|---|---|
| `home-*` | SIMPLE Home (organisation admin) |
| `joins-*` | SIMPLE Join requests |
| `invite-*` | SIMPLE Invite someone |
| `settings-*` | SIMPLE Settings (listing, logo, admins, your account) |
| `login-*`, `forgot-*` | SIMPLE sign in, forgot password (signed out) |
| `setup-*` | SIMPLE setup link, step 1 (password) |
| `master-org-*` | Master: one organisation with the administrator actions |
| `master-mail-*` | Master: Mail page |

Names are `<page>-<width>-<scheme>.png`: widths 1440 (×900), 768 (×1024) and 390 (×844); schemes `dark` and `light` (the
browser's `prefers-color-scheme`, which the console follows when no theme is chosen). Every page had no script error and no
horizontal overflow at all three widths in both schemes. The stub logo is a semi-transparent 1×1 PNG, so its colour follows the card. Rendering found the four defects of ERROR-1141, fixed before these were taken.

`live-*` (2026-12-10) are different: the **real** test master on `myserver` through its Cloudflare tunnel, after the M6
deployment and the ERROR-1142 fix. They show the signed-out pages (`login`, `forgot`) of `beta-test` and the master's
`/console` entry page at 1440 and 390 px, with the real server's headers and CSP. No script error on any of them.
