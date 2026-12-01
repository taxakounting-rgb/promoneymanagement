package com.promoney.core.auth

/**
 * v3 direct signup: full name + email + password (8+). No phone, no currency,
 * no captcha. Same rules (and the same shared test vectors) as web and iOS:
 * shared/validation-specs/signup-vectors.json.
 */
object SignupValidator {
    const val PASSWORD_MIN = 8
    const val NAME_MAX = 100

    data class Input(val name: String, val email: String, val password: String)

    enum class Error(val code: String) {
        INVALID_NAME("invalid_name"),
        INVALID_EMAIL("invalid_email"),
        WEAK_PASSWORD("weak_password"),
    }

    sealed interface Result {
        data class Ok(val value: Input) : Result
        data class Invalid(val error: Error) : Result
    }

    private val whitespace = Regex("\\s+")
    private val emailPattern = Regex("^[^\\s@]+@[^\\s@.]+(\\.[^\\s@.]+)+$")

    fun validate(name: String, email: String, password: String): Result {
        val n = name.trim().replace(whitespace, " ")
        val e = email.trim().lowercase()
        if (n.isEmpty() || n.length > NAME_MAX) return Result.Invalid(Error.INVALID_NAME)
        if (!isEmail(e)) return Result.Invalid(Error.INVALID_EMAIL)
        // Count Unicode code points, not UTF-16 units, like JS [...password].length.
        if (password.codePointCount(0, password.length) < PASSWORD_MIN) return Result.Invalid(Error.WEAK_PASSWORD)
        return Result.Ok(Input(n, e, password))
    }

    fun isEmail(s: String): Boolean = s.length <= 254 && emailPattern.matches(s)
}
