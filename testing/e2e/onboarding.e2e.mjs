// Web: an authenticated new user is sent to the 4-step wizard, step validation
// works, and the RPC receives exact decimal strings. Run via run-onboarding-e2e.sh.
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';

// CommonJS resolution (honours NODE_PATH and a local testing/e2e/node_modules).
const { chromium } = createRequire(import.meta.url)('playwright');

const APP = process.env.APP_URL ?? 'http://localhost:3123';
const STUB = `http://127.0.0.1:${process.env.STUB_PORT ?? 54399}`;

const exp = Math.floor(Date.now() / 1000) + 3600;
const b64 = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
const jwt = [b64({ alg: 'HS256', typ: 'JWT' }), b64({ sub: '11111111-1111-4111-8111-111111111111', exp, role: 'authenticated' }), 'sig'].join('.');
const session = { access_token: jwt, token_type: 'bearer', expires_in: 3600, expires_at: exp, refresh_token: 'r', user: { id: '11111111-1111-4111-8111-111111111111', email: 'ayesha@example.com' } };

const browser = await chromium.launch();
try {
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 } });
  // @supabase/ssr cookie for a project at 127.0.0.1 → storage key "sb-127-auth-token".
  await ctx.addCookies([{ name: 'sb-127-auth-token', value: 'base64-' + b64(session), url: APP }]);
  const page = await ctx.newPage();

  // Signup page: exactly name, email, password.
  const anon = await browser.newPage();
  await anon.goto(`${APP}/signup`);
  assert.deepEqual(await anon.locator('form label').allInnerTexts(), ['Full name', 'Email', 'Password']);
  await anon.close();

  await page.goto(`${APP}/dashboard`);
  assert.equal(new URL(page.url()).pathname, '/onboarding', 'incomplete onboarding redirects to the wizard');
  await page.getByText('Step 1 of 4').waitFor();
  assert.equal(await page.locator('h1').innerText(), 'Welcome, Ayesha');

  await page.selectOption('#ob-currency', 'USD');
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByText('Step 2 of 4').waitFor();
  await page.getByText('Bank – current').click();
  assert.equal(await page.inputValue('#ob-name'), 'Bank account');
  await page.fill('#ob-balance', '1,250.555');
  await page.getByRole('button', { name: 'Continue' }).click();
  assert.equal(await page.locator('p[role=alert]').innerText(), 'Too many decimal places for this currency.');
  await page.fill('#ob-balance', '1,250.50');
  await page.getByRole('button', { name: 'Continue' }).click();

  await page.getByText('Step 3 of 4').waitFor();
  await page.fill('#ob-budget', '900');
  await page.getByRole('button', { name: 'Finish setup' }).click();
  await page.getByText('You’re all set').waitFor();

  const bodies = await (await fetch(`${STUB}/__rpc_bodies`)).json();
  assert.deepEqual(bodies, [{
    p_default_currency: 'USD', p_account_name: 'Bank account', p_account_type: 'bank_current',
    p_opening_balance: '1250.50', p_monthly_budget: '900',
  }], 'exactly one RPC with exact decimal strings');
  console.log('PASS web signup form + 4-step onboarding wizard');
} finally {
  await browser.close();
}
