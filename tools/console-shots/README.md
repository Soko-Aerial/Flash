# Console screenshots against a stub API

Renders the real hub and master console files in headless Chrome, with a stub API that returns fake data, at exact viewport
widths. It checks layout and script health: no script error and no horizontal overflow at 1440, 768 and 390 px. It does
**not** test the server; a real hub and master check is still owed (`CONS-*` in `docs/testing/TEST-BACKLOG.md`).

Why the DevTools protocol: headless Chrome's `--window-size` cannot go below about 500 px wide (measured 504 for 390), so a
"390" screenshot taken that way is a crop. `cdpshot.mjs` sets the viewport with `Emulation.setDeviceMetricsOverride`.

```bash
node tools/console-shots/stub-server.mjs "$PWD" 18731 &                         # the stub API and the console files
"/c/Program Files/Google/Chrome/Application/chrome.exe" --headless=new --disable-gpu --hide-scrollbars \
  --remote-debugging-port=18732 --user-data-dir="<scratch dir>/prof" about:blank &
B=http://127.0.0.1:18731
node tools/console-shots/cdpshot.mjs 18732 <out dir> 390 844 \
  "home=$B/o/acme/console/#/home" "login=$B/o/beta/console/#/login" "master-mail=$B/master/#/mail"
curl -s $B/__unknown                                                            # calls the stub does not answer
```

Each page prints `viewport/scrollWidth` (they must be equal) and the number of script errors and exceptions. Stop both
programs afterwards. First used for M6-5 (ERROR-1141: four defects the unit tests passed).
