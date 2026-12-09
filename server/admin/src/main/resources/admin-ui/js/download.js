// Saves text as a file through a temporary link: recovery codes, exports, bulk invite results. Shared by FULL and SIMPLE pages, so it
// lives apart from the setup wizard (whose module also loads the browser key store a SIMPLE console never uses).

import { h } from './dom.js';

export function downloadText(filename, text) {
  const blob = new Blob([text], { type: 'text/plain;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = h('a', { href: url, download: filename, class: 'sr-only' });
  globalThis.document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
