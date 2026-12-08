// Applies the saved theme before the first paint (a classic script in <head>, so the page never flashes the wrong colours).
(function () {
  try {
    // The same name rule as tenant.js storageName: a console under another base than /admin keeps its own theme (M2).
    var base = document.documentElement.getAttribute('data-base') || '/admin';
    var key = base === '/admin' || !/^(\/[a-z0-9-]+)+$/.test(base) ? 'flash.hub.theme' : 'flash.hub.theme:' + base;
    var saved = window.localStorage.getItem(key);
    if (saved === 'light' || saved === 'dark') document.documentElement.setAttribute('data-theme', saved);
  } catch (e) {
    /* storage blocked: the system theme applies */
  }
})();
