package com.promoney.app.data.remote

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal

/**
 * NUMERIC ⇄ BigDecimal without ever touching a Double. PostgREST sends NUMERIC
 * as a JSON number; kotlinx keeps the literal text, which we parse exactly.
 * We always SEND amounts as strings ("1250.50"); PostgreSQL casts them exactly.
 */
object BigDecimalSerializer : KSerializer<BigDecimal> {
    override val descriptor = PrimitiveSerialDescriptor("BigDecimal", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): BigDecimal =
        if (decoder is JsonDecoder) BigDecimal(decoder.decodeJsonElement().jsonPrimitive.content) else BigDecimal(decoder.decodeString())
    override fun serialize(encoder: Encoder, value: BigDecimal) = encoder.encodeString(value.toPlainString())
}

typealias Dec = @kotlinx.serialization.Serializable(with = BigDecimalSerializer::class) BigDecimal

/**
 * The one JSON configuration for Supabase traffic. Rows carry more columns than
 * the DTOs declare (user_id, created_at…), so unknown keys must be ignored;
 * nulls are omitted on write so DB defaults apply. RowContractTest pins this
 * against real rows dumped from the migrated database.
 */
val AppJson = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
}
