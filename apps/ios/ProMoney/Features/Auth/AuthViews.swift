import SwiftUI

/// Signup is the first screen for new installs; login and reset are pushed from it.
struct AuthFlowView: View {
    var body: some View {
        NavigationStack { SignupView() }
    }
}

struct SignupView: View {
    @Environment(SessionStore.self) private var session
    @State private var vm = AuthViewModel()
    @FocusState private var focus: Field?
    enum Field { case name, email, password }

    var body: some View {
        FormCard {
            Text("Create account").font(.title.bold()).accessibilityAddTraits(.isHeader)
            Text("No phone number, no codes — you can start right away.").foregroundStyle(Theme.muted)
            labeled("Full name") {
                TextField("", text: $vm.name).textContentType(.name).textInputAutocapitalization(.words)
                    .submitLabel(.next).focused($focus, equals: .name).onSubmit { focus = .email }
            }
            labeled("Email") {
                TextField("", text: $vm.email).textContentType(.emailAddress).keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .submitLabel(.next).focused($focus, equals: .email).onSubmit { focus = .password }
            }
            labeled("Password", hint: "At least 8 characters.") {
                SecureField("", text: $vm.password).textContentType(.newPassword)
                    .submitLabel(.go).focused($focus, equals: .password).onSubmit { vm.signUp(session: session) }
            }
            ErrorLine(code: vm.errorCode)
            if vm.confirmationRequired {
                Text("Account created, but this server still requires email confirmation. Ask the administrator to turn off “Confirm email” in Supabase Auth.")
                    .font(.callout).foregroundStyle(Theme.warning)
            }
            PrimaryButton(title: "Create account", loading: vm.loading) { focus = nil; vm.signUp(session: session) }
            NavigationLink("Already have an account? Sign in") { LoginView() }
                .frame(maxWidth: .infinity, minHeight: 44)
        }
        .onChange(of: vm.name) { vm.clearError() }
        .onChange(of: vm.email) { vm.clearError() }
        .onChange(of: vm.password) { vm.clearError() }
        .toolbar(.hidden, for: .navigationBar)
    }
}

struct LoginView: View {
    @Environment(SessionStore.self) private var session
    @State private var vm = AuthViewModel()

    var body: some View {
        FormCard {
            Text("Sign in").font(.title.bold()).accessibilityAddTraits(.isHeader)
            labeled("Email") {
                TextField("", text: $vm.email).textContentType(.username).keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
            }
            labeled("Password") {
                SecureField("", text: $vm.password).textContentType(.password).onSubmit { vm.signIn(session: session) }
            }
            ErrorLine(code: vm.errorCode)
            PrimaryButton(title: "Sign in", loading: vm.loading) { vm.signIn(session: session) }
            NavigationLink("Forgot password?") { ForgotPasswordView() }.frame(maxWidth: .infinity, minHeight: 44)
        }
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Password reset = emailed link. No SMS, no code entry.
struct ForgotPasswordView: View {
    @State private var vm = AuthViewModel()

    var body: some View {
        FormCard {
            Text("Forgot password?").font(.title.bold()).accessibilityAddTraits(.isHeader)
            labeled("Email") {
                TextField("", text: $vm.email).textContentType(.emailAddress).keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
            }
            ErrorLine(code: vm.errorCode)
            if vm.resetSent {
                Text("If an account exists for that email, a reset link is on its way.").foregroundStyle(Theme.income)
            }
            PrimaryButton(title: "Send reset link", loading: vm.loading) { vm.sendReset() }
        }
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Opened from promoney://auth-callback?next=reset.
struct ResetPasswordView: View {
    @Environment(SessionStore.self) private var session
    @State private var vm = AuthViewModel()

    var body: some View {
        FormCard {
            Text("Set new password").font(.title.bold()).accessibilityAddTraits(.isHeader)
            labeled("New password", hint: "At least 8 characters.") {
                SecureField("", text: $vm.password).textContentType(.newPassword)
            }
            ErrorLine(code: vm.errorCode)
            PrimaryButton(title: "Set new password", loading: vm.loading) { vm.updatePassword(session: session) }
        }
    }
}

/// Visible label above a field (not a placeholder), 48 pt minimum height.
@ViewBuilder
func labeled<Field: View>(_ label: String, hint: String? = nil, @ViewBuilder field: () -> Field) -> some View {
    VStack(alignment: .leading, spacing: 6) {
        Text(label).font(.subheadline).foregroundStyle(Theme.textSecondary)
        field().fieldStyle().accessibilityLabel(label)
        if let hint { Text(hint).font(.footnote).foregroundStyle(Theme.muted) }
    }
}
