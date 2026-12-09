import type { APIRoute } from 'astro';
import { INDEXABLE } from '../site';

export const GET: APIRoute = ({ site }) =>
  new Response(INDEXABLE ? `User-agent: *\nAllow: /\n\nSitemap: ${new URL('/sitemap.xml', site)}\n` : 'User-agent: *\nDisallow: /\n');
