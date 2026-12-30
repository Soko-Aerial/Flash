// Which message a refused announcement needs. No DOM and no imports, so node can test it.

/**
 * A full pin list and an edit that lost a race are both answered with 409, so the code is read before the status.
 * @param {{status?: number, code?: string}} error
 * @returns {'pin' | 'conflict' | 'other'}
 */
export function announcementProblem(error) {
  if (error && error.code === 'ERR_PIN_LIMIT') return 'pin';
  if (error && error.status === 409) return 'conflict';
  return 'other';
}
