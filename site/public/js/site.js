// Theme switch, mobile menu and the contact form. No libraries, no tracking.
(function () {
  'use strict';
  var root = document.documentElement;
  var darkQuery = window.matchMedia('(prefers-color-scheme: dark)');
  var reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');

  function saved() {
    try { return localStorage.getItem('theme') || 'system'; } catch (e) { return 'system'; }
  }
  function effective(choice) {
    return choice === 'system' ? (darkQuery.matches ? 'dark' : 'light') : choice;
  }
  function apply(choice) {
    if (choice === 'system') root.removeAttribute('data-theme');
    else root.setAttribute('data-theme', choice);
    try {
      if (choice === 'system') localStorage.removeItem('theme');
      else localStorage.setItem('theme', choice);
    } catch (e) {}
    syncThemeColor();
  }
  function syncThemeColor() {
    var bg = getComputedStyle(root).getPropertyValue('--md-surface').trim();
    document.querySelectorAll('meta[name="theme-color"]').forEach(function (m) { m.setAttribute('content', bg); });
  }

  // A circle of the new theme grows out of the control that was used. Plain swap when the browser has no
  // view transitions or the user asks for reduced motion.
  function switchTo(choice, origin) {
    var changes = effective(choice) !== effective(saved());
    if (!changes || !document.startViewTransition || reduceMotion.matches) { apply(choice); return; }
    var r = origin.getBoundingClientRect();
    var x = r.left + r.width / 2, y = r.top + r.height / 2;
    var radius = Math.hypot(Math.max(x, innerWidth - x), Math.max(y, innerHeight - y));
    root.classList.add('theme-switching');
    var t = document.startViewTransition(function () { apply(choice); });
    t.ready.then(function () {
      root.animate(
        { clipPath: ['circle(0px at ' + x + 'px ' + y + 'px)', 'circle(' + radius + 'px at ' + x + 'px ' + y + 'px)'] },
        { duration: 520, easing: 'cubic-bezier(.2, 0, 0, 1)', pseudoElement: '::view-transition-new(root)' }
      );
    });
    t.finished.finally(function () { root.classList.remove('theme-switching'); });
  }

  document.querySelectorAll('[data-theme-toggle]').forEach(function (group) {
    var current = saved();
    group.querySelectorAll('input').forEach(function (input) {
      input.checked = input.value === current;
      input.addEventListener('change', function () {
        if (input.checked) switchTo(input.value, input.parentElement);
      });
    });
  });
  darkQuery.addEventListener('change', syncThemeColor);
  syncThemeColor();

  // Mobile menu.
  var button = document.querySelector('[data-nav-button]');
  var menu = document.getElementById('mobile-nav');
  if (button && menu) {
    button.addEventListener('click', function () {
      var open = button.getAttribute('aria-expanded') !== 'true';
      button.setAttribute('aria-expanded', String(open));
      menu.hidden = !open;
    });
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape' && button.getAttribute('aria-expanded') === 'true') {
        button.setAttribute('aria-expanded', 'false');
        menu.hidden = true;
        button.focus();
      }
    });
  }

  // Contact form: sends with fetch and shows the result in place. Without script it posts normally and the
  // handler redirects to /contact/sent or /contact/failed.
  var form = document.querySelector('[data-contact-form]');
  if (form) {
    var status = form.querySelector('[data-status]');
    var submit = form.querySelector('button[type="submit"]');
    form.addEventListener('submit', function (e) {
      e.preventDefault();
      if (!form.reportValidity()) return;
      submit.disabled = true;
      status.className = 'form-status';
      status.textContent = 'Sending…';
      fetch(form.action, {
        method: 'POST',
        headers: { Accept: 'application/json' },
        body: new URLSearchParams(new FormData(form)),
      })
        .then(function (res) { return res.json().then(function (body) { return { ok: res.ok, body: body }; }); })
        .then(function (r) {
          if (!r.ok || !r.body.ok) throw new Error(r.body && r.body.error);
          form.reset();
          status.className = 'form-status ok';
          status.textContent = 'Thanks, your message is on its way. You’ll get a reply by email.';
        })
        .catch(function (err) {
          status.className = 'form-status error';
          status.textContent = (err && err.message) || 'Your message couldn’t be sent. Please email us instead.';
        })
        .finally(function () { submit.disabled = false; status.focus(); });
    });
  }
})();
