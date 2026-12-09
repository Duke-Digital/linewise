/** Site-wide settings. */

/**
 * False until launch: every page says noindex and robots.txt turns crawlers away. The site sits behind
 * a login until then too. Flip to true when testers are wanted.
 */
export const INDEXABLE = false;

export const CONTACT_EMAIL = 'support@dukedigital.tech';

/** Store listings. href null = not listed yet, shown as "Coming soon". */
export const STORES = [
  { id: 'play', label: 'Google Play', kicker: 'Get it on', href: null as string | null },
  { id: 'apple', label: 'App Store', kicker: 'Download on the', href: null as string | null },
  { id: 'izzy', label: 'IzzyOnDroid', kicker: 'Get it on', href: null as string | null },
];

export const NAV = [
  { href: '/docs', label: 'Docs' },
  { href: '/faq', label: 'FAQ' },
  { href: '/privacy', label: 'Privacy' },
  { href: '/contact', label: 'Contact' },
];

/**
 * The privacy policy's effective date (ISO), set on the day it is first published (docs/PRIVACY.md).
 * Null shows the page as a draft.
 */
export const PRIVACY_EFFECTIVE: string | null = null;
