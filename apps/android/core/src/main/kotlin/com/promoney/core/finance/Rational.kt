package com.promoney.core.finance

import java.math.BigDecimal
import java.math.BigInteger

/** Exact rational used where the spec requires one rounding at the very end (health score). */
class Rational private constructor(val num: BigInteger, val den: BigInteger) : Comparable<Rational> {
    operator fun plus(o: Rational) = of(num * o.den + o.num * den, den * o.den)
    operator fun minus(o: Rational) = of(num * o.den - o.num * den, den * o.den)
    operator fun times(o: Rational) = of(num * o.num, den * o.den)
    operator fun div(o: Rational): Rational { require(o.num.signum() != 0) { "division_by_zero" }; return of(num * o.den, den * o.num) }
    override fun compareTo(other: Rational) = (num * other.den).compareTo(other.num * den)
    fun signum() = num.signum()
    fun clamp(lo: Rational, hi: Rational) = if (this < lo) lo else if (this > hi) hi else this

    /** Half-even rounding to [places] decimals. */
    fun round(places: Int): BigDecimal {
        val scaled = num * BigInteger.TEN.pow(places)
        val qr = scaled.divideAndRemainder(den)
        var q = qr[0]
        val twice = qr[1].abs().shiftLeft(1)
        val c = twice.compareTo(den)
        if (c > 0 || (c == 0 && q.testBit(0))) q += BigInteger.valueOf(scaled.signum().toLong().let { if (it == 0L) 1 else it })
        return BigDecimal(q, places)
    }

    override fun equals(other: Any?) = other is Rational && compareTo(other) == 0
    override fun hashCode() = num.hashCode() * 31 + den.hashCode()
    override fun toString() = "$num/$den"

    companion object {
        fun of(n: BigInteger, d: BigInteger): Rational {
            require(d.signum() != 0) { "zero denominator" }
            val g = n.gcd(d).let { if (it.signum() == 0) BigInteger.ONE else it }
            val s = if (d.signum() < 0) -1 else 1
            return Rational(n / g * BigInteger.valueOf(s.toLong()), d / g * BigInteger.valueOf(s.toLong()))
        }
        fun of(n: Long, d: Long = 1) = of(BigInteger.valueOf(n), BigInteger.valueOf(d))
        fun of(d: BigDecimal): Rational =
            if (d.scale() >= 0) of(d.unscaledValue(), BigInteger.TEN.pow(d.scale())) else of(d.toBigIntegerExact(), BigInteger.ONE)
        val ZERO = of(0)
        val ONE = of(1)
    }
}
