package com.promoney.core.ui

/**
 * Order and visibility of dashboard cards, stored as one string, e.g. "net_worth,month,-health,accounts".
 * A leading '-' hides a card. (The balance hero, quick actions and last transactions are always shown.) Unknown ids are dropped and cards added in a later app version are
 * appended (visible), so an old saved layout never hides new features or crashes.
 */
object DashboardLayout {
    data class Item(val id: String, val visible: Boolean)

    val DEFAULT_ORDER = listOf("budget", "health", "accounts", "cards")

    fun parse(saved: String?, known: List<String> = DEFAULT_ORDER): List<Item> {
        val seen = LinkedHashMap<String, Boolean>()
        saved.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { token ->
            val id = token.removePrefix("-")
            if (id in known && id !in seen) seen[id] = !token.startsWith("-")
        }
        known.forEach { if (it !in seen) seen[it] = true }
        return seen.map { (id, v) -> Item(id, v) }
    }

    fun serialize(items: List<Item>): String = items.joinToString(",") { (if (it.visible) "" else "-") + it.id }

    fun move(items: List<Item>, index: Int, delta: Int): List<Item> {
        val to = index + delta
        if (index !in items.indices || to !in items.indices) return items
        return items.toMutableList().apply { add(to, removeAt(index)) }
    }

    fun toggle(items: List<Item>, id: String): List<Item> = items.map { if (it.id == id) it.copy(visible = !it.visible) else it }
}

/** Semantic version comparison for the update check ("0.2.0" vs "0.10.1"; a "-suffix" is ignored). */
object AppVersion {
    fun compare(a: String, b: String): Int {
        fun parts(v: String) = v.trim().substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    enum class Update { NONE, OPTIONAL, REQUIRED }

    fun check(current: String, minSupported: String, latest: String): Update = when {
        compare(current, minSupported) < 0 -> Update.REQUIRED
        compare(current, latest) < 0 -> Update.OPTIONAL
        else -> Update.NONE
    }
}
