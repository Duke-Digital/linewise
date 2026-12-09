// Runs before first paint: applies a saved Light or Dark choice. "System" (or nothing saved) leaves the
// attribute off, and the CSS follows prefers-color-scheme.
(function () {
  try {
    var t = localStorage.getItem('theme');
    if (t === 'light' || t === 'dark') document.documentElement.setAttribute('data-theme', t);
  } catch (e) {}
})();
