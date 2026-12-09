/** Site-wide settings. */

/** Whether search engines may index the site. False makes every page noindex and robots.txt turn crawlers away. */
export const INDEXABLE = true;

/** The source code and releases. */
export const GITHUB = 'https://github.com/Duke-Digital/linewise';

export const CONTACT_EMAIL = 'support@dukedigital.tech';

/** Store listings. href null = not listed yet, shown as "Coming soon". */
export const STORES = [
  { id: 'github', label: 'GitHub', kicker: 'Download from', href: GITHUB + '/releases/latest' as string | null },
  { id: 'obtainium', label: 'Obtainium', kicker: 'Get updates with', href: 'https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Duke-Digital/linewise' as string | null },
  { id: 'play', label: 'Google Play', kicker: 'Get it on', href: null as string | null },
  { id: 'apple', label: 'App Store', kicker: 'Download on the', href: null as string | null },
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
export const PRIVACY_EFFECTIVE: string | null = '2026-12-09';
