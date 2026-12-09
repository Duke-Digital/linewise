// Writes src/icons.json: Material Symbols Rounded (the same set and style as the app's icons,
// tools/icons/fetch_symbols.py) as SVG path data for the viewBox "0 -960 960 960".
// Source: github.com/google/material-design-icons, Apache License 2.0. Run with `npm run icons`.
import { writeFileSync } from 'node:fs';

const NAMES = [
  'upload_file', 'mic', 'record_voice_over', 'visibility_off', 'trending_up', 'directions_car', 'share',
  'lock', 'event', 'ink_highlighter', 'history', 'desktop_windows', 'light_mode', 'dark_mode', 'menu',
  'close', 'play_arrow', 'pause', 'skip_next', 'skip_previous', 'arrow_forward', 'mail', 'check_circle',
  'download', 'groups', 'help', 'description', 'android', 'phone_iphone', 'shopping_bag', 'chevron_right',
];
const src = (n) => `https://raw.githubusercontent.com/google/material-design-icons/master/symbols/web/${n}/materialsymbolsrounded/${n}_24px.svg`;
const out = {};
for (const n of NAMES) {
  const res = await fetch(src(n));
  if (!res.ok) throw new Error(`${n}: ${res.status}`);
  const svg = await res.text();
  out[n] = [...svg.matchAll(/ d="([^"]+)"/g)].map((m) => m[1]).join(' ');
}
writeFileSync(new URL('../src/icons.json', import.meta.url), JSON.stringify(out, null, 1) + '\n');
console.log(Object.keys(out).length, 'icons');
