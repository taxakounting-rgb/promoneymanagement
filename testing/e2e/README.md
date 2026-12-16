# End-to-end tests

| Test | What it proves | Run |
|---|---|---|
| `onboarding.e2e.mjs` | Web signup asks only for name, email and password; a signed-in user without onboarding is redirected to the 4-step wizard; step validation (currency precision) works; `complete_onboarding` is called **once** with exact decimal strings | `testing/e2e/run-onboarding-e2e.sh` (CI: `web.yml` → `e2e-onboarding`) |

`stub-supabase.mjs` is a tiny fake of the Supabase HTTP API (auth user, profiles, currencies, the onboarding RPC). It lets the browser test run without a Supabase project; the database side of the same flow is covered by `backend/supabase/tests/070_onboarding.test.sql`. Full-stack E2E against a real dev project (signup → onboarding → login on web, Android and iOS) is backlog C-2.
