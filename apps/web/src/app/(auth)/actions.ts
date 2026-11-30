'use server';
import { headers } from 'next/headers';
import { redirect } from 'next/navigation';
import { createClient } from '@/lib/supabase/server';
import { errorKey, type FormState } from '@/lib/errors';

const SUPPORTED_CURRENCIES = new Set(['PKR', 'USD', 'AED', 'SAR', 'GBP', 'EUR', 'CAD', 'AUD', 'INR']);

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

export async function signUp(_: FormState, fd: FormData): Promise<FormState> {
  const email = str(fd, 'email');
  const password = typeof fd.get('password') === 'string' ? (fd.get('password') as string) : '';
  const displayName = str(fd, 'display_name').slice(0, 100);
  const currency = SUPPORTED_CURRENCIES.has(str(fd, 'currency')) ? str(fd, 'currency') : 'PKR';
  const language = str(fd, 'language') === 'ur' ? 'ur' : 'en';
  if (!email || !password) return { ok: false, error: 'required' };
  if (password.length < 10) return { ok: false, error: 'weak_password' };
  const supabase = await createClient();
  const { data, error } = await supabase.auth.signUp({
    email,
    password,
    options: {
      emailRedirectTo: `${await origin()}/auth/callback?next=/dashboard`,
      // Read by the on_auth_user_created trigger to create the profile.
      data: { display_name: displayName, default_currency: currency, language },
    },
  });
  if (error) return { ok: false, error: errorKey(error) };
  if (data.session) redirect('/dashboard');   // email confirmation disabled in this project
  return { ok: true, message: 'checkEmail' };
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
  if (password.length < 10) return { ok: false, error: 'weak_password' };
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
