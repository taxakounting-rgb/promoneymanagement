# iOS app (Swift + SwiftUI) — paused

**Paused by product decision: Android first.** The sign-up, sign-in, password reset and 4-step onboarding sources and the `ProMoneyCore` package are kept here, but they have never been compiled (no Swift toolchain where they were written). Resume with `swift test --package-path ProMoneyCore` and the `ios.yml` simulator build, then port the Android feature set (the Kotlin `core` module is the reference).
