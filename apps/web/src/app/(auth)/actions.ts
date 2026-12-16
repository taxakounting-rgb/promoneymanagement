'use server';
import { headers } from 'next/headers';
import { redirect } from 'next/navigation';
import { createClient } from '@/lib/supabase/server';
import { errorKey, type FormState } from '@/lib/errors';
import { PASSWORD_MIN, validateSignup } from '@/lib/validation';

async function origin(): Promise<string> {
  const h = await headers();
  const fromEnv = process.env.NEXT_PUBLIC_APP_URL;
  if (fromEnv) return fromEnv.replace(/\/$/, '');
  const host = h.get('x-forwarded-host') ?? h.get('host') ?? 'localhost:3000';
  const proto = h.get('x-forwarded-proto') ?? (host.startsWith('localhost') ? 'http' : 'https');
  return `${proto}://${host}`;
}

/** Only allow same-site relative redirects (prevents open redirects). */
function safeNext(v: FormDataEntryValue | null): string {
  const s = typeof v === 'string' ? v : '';
  return s.startsWith('/') && !s.startsWith('//') ? s : '/dashboard';
}

const str = (fd: FormData, k: string) => (typeof fd.get(k) === 'string' ? (fd.get(k) as string).trim() : '');

export async function signIn(_: FormState, fd: FormData): Promise<FormState> {
  const email = str(fd, 'email');
  const password = typeof fd.get('password') === 'string' ? (fd.get('password') as string) : '';
  if (!email || !password) return { ok: false, error: 'required' };
  const supabase = await createClient();
  const { error } = await supabase.auth.signInWithPassword({ email, password });
  if (error) return { ok: false, error: errorKey(error) };
  redirect(safeNext(fd.get('next')));
}

/**
 * v3 direct signup: full name + email + password → signed in → onboarding wizard.
 * No phone, no SMS/OTP, no captcha, no confirmation gate (Supabase "Confirm email" is off).
 * Currency is chosen in onboarding step 1, not here.
 */
export async function signUp(_: FormState, fd: FormData): Promise<FormState> {
  const v = validateSignup({ name: fd.get('display_name'), email: fd.get('email'), password: fd.get('password') });
  if (!v.ok) return { ok: false, error: v.error };
  const supabase = await createClient();
  const { data, error } = await supabase.auth.signUp({
    email: v.value.email,
    password: v.value.password,
    options: {
      emailRedirectTo: `${await origin()}/auth/callback?next=/dashboard&verify=1`,
      // Read by the on_auth_user_created trigger to create the profile.
      data: { display_name: v.value.name },
    },
  });
  if (error) return { ok: false, error: errorKey(error) };
  if (data.session) redirect('/onboarding');
  // Only reachable if the Supabase project still has "Confirm email" switched on.
  return { ok: true, message: 'checkEmail' };
}

/**
 * Optional email verification (never required): emails a one-time sign-in link.
 * Returning through it lets /auth/callback call mark_email_verified().
 */
export async function sendVerificationLink(_: FormState): Promise<FormState> {
  const supabase = await createClient();
  const { data: { user } } = await supabase.auth.getUser();
  if (!user?.email) return { ok: false, error: 'generic' };
  const { error } = await supabase.auth.signInWithOtp({
    email: user.email,
    options: { shouldCreateUser: false, emailRedirectTo: `${await origin()}/auth/callback?next=/dashboard&verify=1` },
  });
  if (error) return { ok: false, error: errorKey(error) };
  return { ok: true, message: 'verifySent' };
}

export async function requestPasswordReset(_: FormState, fd: FormData): Promise<FormState> {
  const email = str(fd, 'email');
  if (!email) return { ok: false, error: 'required' };
  const supabase = await createClient();
  const { error } = await supabase.auth.resetPasswordForEmail(email, {
    redirectTo: `${await origin()}/auth/callback?next=/reset-password`,
  });
  // Same answer whether or not the account exists (no account enumeration).
  if (error && error.status === 429) return { ok: false, error: 'rate_limited' };
  return { ok: true, message: 'resetSent' };
}

export async function updatePassword(_: FormState, fd: FormData): Promise<FormState> {
  const password = typeof fd.get('password') === 'string' ? (fd.get('password') as string) : '';
  if ([...password].length < PASSWORD_MIN) return { ok: false, error: 'weak_password' };
  const supabase = await createClient();
  const { error } = await supabase.auth.updateUser({ password });
  if (error) return { ok: false, error: errorKey(error) };
  redirect('/dashboard');
}

export async function signOut() {
  const supabase = await createClient();
  await supabase.auth.signOut({ scope: 'local' });
  redirect('/login');
}
