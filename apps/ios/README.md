# iOS app (Swift + SwiftUI)

Phase 1 (brief v3.0): **direct signup → 4-step onboarding → dashboard placeholder**, all native SwiftUI (no WebView). iOS 17+, iPhone and iPad.

| Part | What | Verified |
|---|---|---|
| `ProMoneyCore/` (Swift package, no UI) | `SignupValidator`, `AmountParser`/`Money` (Foundation `Decimal`, banker's rounding), `OnboardingState` state machine, `PinLockoutPolicy`: the same rules and shared vectors as web and Android | `swift test --package-path ProMoneyCore` in `.github/workflows/ios.yml` (Linux + macOS) |
| `ProMoney/` (app) | SwiftUI + `@Observable`; supabase-swift (PKCE, session in Keychain); `promoney://auth-callback` links | Simulator build in `ios.yml` |

```bash
cp Config/Secrets.xcconfig.example Config/Secrets.xcconfig   # PUBLIC Supabase URL/anon key
```
```bash
brew install xcodegen && xcodegen generate && open ProMoney.xcodeproj
```
> Authored without a Swift toolchain. The first compile happens in CI; treat the iOS sources as unverified until `ios.yml` is green.

Spec: [docs/ux/ios-spec.md](../../docs/ux/ios-spec.md).
