import { signIn } from '../actions';
import { ActionForm } from '@/components/ActionForm';

export const metadata = { title: 'Sign in - ProMoney Admin' };

export default function LoginPage() {
  return (
    <main className="flex min-h-dvh items-center justify-center p-4">
      <div className="card w-full max-w-sm space-y-5">
        <div>
          <p className="text-xl font-bold"><span className="text-[#9DB8FF]">Pro</span>Money <span className="text-muted">Admin</span></p>
          <p className="muted mt-1">Sign in with an account that has admin access.</p>
        </div>
        <ActionForm action={signIn} submit="Sign in">
          <div>
            <label className="label" htmlFor="email">Email</label>
            <input id="email" name="email" type="email" autoComplete="username" required className="input" />
          </div>
          <div>
            <label className="label" htmlFor="password">Password</label>
            <input id="password" name="password" type="password" autoComplete="current-password" required className="input" />
          </div>
        </ActionForm>
      </div>
    </main>
  );
}
