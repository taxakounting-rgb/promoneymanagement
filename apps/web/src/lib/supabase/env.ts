// Public values only. The service-role key must NEVER be referenced in this app.
export function supabaseEnv(): { url: string; key: string } {
  const url = process.env.NEXT_PUBLIC_SUPABASE_URL;
  const key = process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY;
  if (!url || !key) {
    throw new Error(
      'Missing NEXT_PUBLIC_SUPABASE_URL / NEXT_PUBLIC_SUPABASE_ANON_KEY. Set them in Vercel → Settings → Environment Variables (or apps/web/.env.local).',
    );
  }
  return { url, key };
}

/**
 * Auth cookie hardening. Every Supabase call in this app runs on the server
 * (Server Components, Server Actions, middleware), so the browser never needs to
 * read the session: cookies are httpOnly, Secure in production, and SameSite=Lax
 * (Strict would drop the session on the return from email links and OAuth — D-09).
 */
export const authCookieOptions = {
  httpOnly: true,
  secure: process.env.NODE_ENV === 'production',
  sameSite: 'lax' as const,
  path: '/',
};
