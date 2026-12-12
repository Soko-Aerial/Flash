// The master console loads the hub console's building blocks from `ui/shared/` (MasterConsoleWeb.SHARED). On disk they are
// the admin module's files, so node resolves `master-ui/shared/...` to `admin-ui/...`, as the server does over HTTP.
import { registerHooks } from 'node:module';
import { pathToFileURL, fileURLToPath } from 'node:url';
import { join, dirname } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
export const MASTER_UI = join(here, '../src/main/resources/master-ui');
export const ADMIN_UI = join(here, '../../admin/src/main/resources/admin-ui');
const SHARED_PREFIX = pathToFileURL(join(MASTER_UI, 'shared')).href + '/';
const ADMIN_PREFIX = pathToFileURL(ADMIN_UI).href + '/';

registerHooks({
  resolve(specifier, context, next) {
    if ((specifier.startsWith('.') || specifier.startsWith('/')) && context.parentURL) {
      const url = new URL(specifier, context.parentURL).href;
      if (url.startsWith(SHARED_PREFIX)) return next(ADMIN_PREFIX + url.slice(SHARED_PREFIX.length), context);
    }
    return next(specifier, context);
  },
});
