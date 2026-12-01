# Android app (Kotlin + Jetpack Compose)

Phase 1 (brief v3.0): **direct signup → 4-step onboarding → dashboard placeholder**, natively in Compose (no WebView).

| Module | What | Verified |
|---|---|---|
| `core/` (included build, pure Kotlin/JVM) | `SignupValidator`, `AmountParser`/`Money` (BigDecimal, HALF_EVEN), `OnboardingWizard` state machine, `PinLockoutPolicy` | `./gradlew -p core test` — 14 JUnit 5 tests, incl. the shared signup vectors |
| `app/` | Compose + Material 3 + Hilt + Navigation; supabase-kt (Auth PKCE, Postgrest); session in `EncryptedSharedPreferences` (Keystore); `FLAG_SECURE`; deep links `promoney://auth-callback` | Built by `.github/workflows/android.yml` (`assembleDebug` + `lintDebug`) |

Screens: Sign up (name, email, password) · Sign in · Forgot password (email link) · Set new password (from the link) · Onboarding (currency → first account → monthly budget, skippable → done) · Home (optional verify-email banner, sign out).

```bash
cp local.properties.example local.properties   # sdk.dir + PUBLIC Supabase URL/anon key
```
```bash
./gradlew -p core test && ./gradlew :app:assembleDebug
```
Design tokens are compiled straight from `shared/design-tokens/dist/ProMoneyTokens.kt`. Spec: [docs/ux/android-spec.md](../../docs/ux/android-spec.md).
