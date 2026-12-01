import { NextResponse, type NextRequest } from 'next/server';
import type { EmailOtpType } from '@supabase/supabase-js';
import { createClient } from '@/lib/supabase/server';

/** Handles sign-in links (incl. optional email verification), password-reset and OAuth return links. */
export async function GET(request: NextRequest) {
  const url = request.nextUrl;
  const rawNext = url.searchParams.get('next') ?? '/dashboard';
  const next = rawNext.startsWith('/') && !rawNext.startsWith('//') ? rawNext : '/dashboard';
  const supabase = await createClient();

  const code = url.searchParams.get('code');
  const tokenHash = url.searchParams.get('token_hash');
  const type = url.searchParams.get('type') as EmailOtpType | null;

  let ok = false;
  if (code) {
    ok = !(await supabase.auth.exchangeCodeForSession(code)).error;
  } else if (tokenHash && type) {
    ok = !(await supabase.auth.verifyOtp({ token_hash: tokenHash, type })).error;
  }

  // Optional verification: the session now comes from the emailed link (amr = otp),
  // which the database checks before stamping profiles.email_verified_at.
  if (ok && url.searchParams.get('verify') === '1') {
    await supabase.rpc('mark_email_verified');
  }

  const to = url.clone();
  to.search = '';
  to.pathname = ok ? next : '/login';
  if (!ok) to.searchParams.set('error', 'callback');
  return NextResponse.redirect(to);
}
