// Contact form handler for linewise.dukedigital.tech.
//
// POST /api/contact (nginx proxies it here) with name, email, topic, message and the "website" honeypot.
// Sends one email through the SMTP account in the environment and answers JSON (fetch) or a redirect to
// /contact/sent or /contact/failed (a plain form post). Nothing is logged or stored: not the message, not
// the address, not the IP. A rate limit per IP is kept in memory only, and forgotten after an hour.
import http from 'node:http';
import nodemailer from 'nodemailer';

const env = (k, d) => process.env[k] ?? d;
const PORT = Number(env('PORT', 8790));
const HOST = env('HOST', '127.0.0.1');
const MAIL_TO = env('MAIL_TO', 'support@dukedigital.tech');
const MAIL_FROM = env('MAIL_FROM', env('SMTP_USER'));
const LIMIT = Number(env('LIMIT_PER_HOUR', 5));

// SMTP_SECURE=true for port 465 (TLS from the start); false for 587, which must then upgrade with STARTTLS:
// requireTLS refuses to send in plain text if the server doesn't offer it.
const secure = env('SMTP_SECURE', 'true') === 'true';
const transport = nodemailer.createTransport({
  host: env('SMTP_HOST'),
  port: Number(env('SMTP_PORT', 465)),
  secure,
  requireTLS: !secure,
  auth: { user: env('SMTP_USER'), pass: env('SMTP_PASS') },
});

const recent = new Map(); // ip -> timestamps of the last hour
function allowed(ip) {
  const now = Date.now();
  const times = (recent.get(ip) ?? []).filter((t) => now - t < 3600_000);
  if (times.length >= LIMIT) { recent.set(ip, times); return false; }
  times.push(now);
  recent.set(ip, times);
  return true;
}
setInterval(() => {
  const now = Date.now();
  for (const [ip, times] of recent) if (times.every((t) => now - t >= 3600_000)) recent.delete(ip);
}, 600_000).unref();

const oneLine = (s, max) => String(s ?? '').replace(/[\r\n\t]+/g, ' ').trim().slice(0, max);
const isEmail = (s) => /^[^\s@<>,;"]+@[^\s@<>,;"]+\.[^\s@<>,;"]+$/.test(s);

function answer(req, res, status, body) {
  if ((req.headers.accept ?? '').includes('application/json')) {
    res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
    res.end(JSON.stringify(body));
  } else {
    res.writeHead(303, { Location: body.ok ? '/contact/sent' : '/contact/failed', 'Cache-Control': 'no-store' });
    res.end();
  }
}

const server = http.createServer((req, res) => {
  if (req.method !== 'POST' || req.url !== '/api/contact') { res.writeHead(404); res.end(); return; }
  let size = 0;
  const chunks = [];
  req.on('data', (c) => {
    size += c.length;
    if (size > 32_768) { res.writeHead(413); res.end(); req.destroy(); return; }
    chunks.push(c);
  });
  req.on('end', async () => {
    if (res.writableEnded) return;
    const form = new URLSearchParams(Buffer.concat(chunks).toString('utf8'));
    // A bot filled the hidden field: pretend it worked.
    if (form.get('website')) return answer(req, res, 200, { ok: true });

    const name = oneLine(form.get('name'), 120);
    const email = oneLine(form.get('email'), 200);
    const topic = oneLine(form.get('topic'), 80) || 'Message';
    const message = String(form.get('message') ?? '').trim().slice(0, 5000);
    if (!name || !email || message.length < 10) return answer(req, res, 400, { ok: false, error: 'Please fill in your name, email and a message.' });
    if (!isEmail(email)) return answer(req, res, 400, { ok: false, error: 'That email address doesn’t look right.' });

    const ip = String(req.headers['x-real-ip'] ?? req.socket.remoteAddress);
    if (!allowed(ip)) return answer(req, res, 429, { ok: false, error: 'Too many messages. Please try again later, or email us.' });

    try {
      await transport.sendMail({
        from: { name: 'Linewise website', address: MAIL_FROM },
        to: MAIL_TO,
        replyTo: { name, address: email },
        subject: `[Linewise] ${topic}, from ${name}`,
        text: `${message}\n\n--\n${name} <${email}>\nSent with the contact form on linewise.dukedigital.tech.`,
      });
      answer(req, res, 200, { ok: true });
    } catch {
      // Deliberately not logged: the error can carry the message or address. Check SMTP settings by hand.
      answer(req, res, 502, { ok: false, error: 'Your message couldn’t be sent. Please email us instead.' });
    }
  });
});
server.listen(PORT, HOST);
