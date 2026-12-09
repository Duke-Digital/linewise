import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { marked } from 'marked';

/** The repository root: builds run from site/ (npm run build). Pages read the app's own documents from it. */
const repo = (path: string) => resolve(process.cwd(), '..', path);
const docs = (name: string) => repo(`docs/${name}`);

/**
 * docs/PRIVACY.md, as published: the draft note above the first `---` is for the repo only, and the
 * `# ` title becomes the page heading.
 */
export function privacyPolicy() {
  const source = readFileSync(docs('PRIVACY.md'), 'utf8');
  const parts = source.split(/^---\s*$/m);
  const body = (parts.length > 1 ? parts.slice(1).join('---') : source).trim();
  return { html: marked.parse(body, { async: false }) as string };
}

/** A licence text bundled with the app (shared/src/commonMain/composeResources/files/licences). */
export function appLicence(file: string) {
  return readFileSync(repo(`shared/src/commonMain/composeResources/files/licences/${file}`), 'utf8').trim();
}
