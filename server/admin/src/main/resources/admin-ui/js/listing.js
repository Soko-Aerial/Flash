// The "Organisation list" card of a tenant console (MASTER-MULTITENANT-PLAN §8.3, D-6 switch 2): pure decisions, so the
// four switch combinations and the description rules are tested without a page.

/** What `GET /org/listing` answers on a standalone hub: the card is not shown at all (D-12). */
export function listingAvailable(error) {
  return !(error && error.status === 404);
}

/**
 * The row of the organisation's own switch. While the operator's switch is off the row is disabled and says why; the
 * organisation's choice is still shown, because it is kept and takes effect once the operator allows listing.
 */
export function listingRow(state) {
  const blocked = !state.allowedByMaster;
  return {
    checked: Boolean(state.listedByOrg),
    disabled: blocked,
    note: blocked ? 'settings.listing.blocked' : 'settings.listing.help',
    visible: Boolean(state.visible),
  };
}

/** Code points, as the hub counts them (an emoji is one character, not two). */
export function codePoints(text) {
  return [...String(text)].length;
}

// The characters `OneLineText.invisible` drops (bidi overrides and isolates, zero-width marks, BOM, Arabic letter mark).
const INVISIBLE = /[\u202a-\u202e\u2066-\u2069\u200b-\u200f\u2060\ufeff\u061c]/gu;

/**
 * `OneLineText.clean` (behind `OrgDescription.clean`) in the browser, so the counter and the Save button agree with the
 * hub: NFC, invisible marks and unpaired surrogates dropped, every run of spaces, line breaks and control characters one
 * space, trimmed. The hub cleans again and its answer is what the card shows after saving.
 */
export function cleanDescription(text) {
  return String(text).normalize('NFC').replace(INVISIBLE, '').replace(/\p{Cs}/gu, '').replace(/[\s\p{Cc}\p{Zs}\p{Zl}\p{Zp}]+/gu, ' ').trim();
}

/** null when [text] can be saved, else the string key of the reason. */
export function descriptionProblem(text, max) {
  return codePoints(cleanDescription(text)) > max ? 'settings.listing.description.tooLong' : null;
}

/** The changes the Save button sends, in order; each is its own confirmed request. */
export function listingChanges(state, nextListed, nextDescription) {
  const changes = [];
  if (state.allowedByMaster && Boolean(nextListed) !== Boolean(state.listedByOrg)) {
    changes.push({ path: '/org/listing', body: { listed: Boolean(nextListed) }, target: 'org.listed=' + Boolean(nextListed) });
  }
  if (cleanDescription(nextDescription) !== state.description) {
    changes.push({ path: '/org/description', body: { description: nextDescription }, target: 'org.description=' + nextDescription });
  }
  return changes;
}
