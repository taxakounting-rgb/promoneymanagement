package com.promoney.core

import com.promoney.core.auth.SignupValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Runs the same vectors as web (validation.test.ts) and iOS (ProMoneyCoreTests). */
class SignupValidatorTest {
    private val vectors = File(System.getProperty("promoney.sharedDir"), "validation-specs/signup-vectors.json")
        .readText().let { Json.parseToJsonElement(it).jsonObject["cases"]!!.jsonArray }

    @Test
    fun `shared signup vectors`() {
        assertTrue(vectors.size >= 10)
        for (v in vectors) {
            val c = v.jsonObject
            val s = { k: String -> c[k]!!.jsonPrimitive.content }
            val r = SignupValidator.validate(s("name"), s("email"), s("password"))
            if (s("expect") == "ok") {
                val ok = r as? SignupValidator.Result.Ok ?: error("expected ok for $c, got $r")
                assertEquals(s("normalizedName"), ok.value.name)
                assertEquals(s("normalizedEmail"), ok.value.email)
            } else {
                assertEquals(SignupValidator.Result.Invalid(SignupValidator.Error.entries.first { it.code == s("expect") }), r, "$c")
            }
        }
    }

    @Test
    fun `password length counts code points not UTF-16 units`() {
        // 7 emoji = 14 UTF-16 units but 7 characters: still too short.
        val r = SignupValidator.validate("A", "a@b.co", "😀😀😀😀😀😀😀")
        assertEquals(SignupValidator.Result.Invalid(SignupValidator.Error.WEAK_PASSWORD), r)
    }
}
