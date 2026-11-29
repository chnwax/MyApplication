package com.example.animelist

/**
 * Polish noun forms after a number: 1 wynik, 2–4 wyniki (but 12–14 wyników), 5+ wyników.
 * Fixed "N wyników" strings read "1 wyników" / "3 wyników" for every short result list.
 */
object PolishPlural {
    fun form(count: Int, one: String, few: String, many: String): String {
        val mod10 = count % 10
        val mod100 = count % 100
        return when {
            count == 1 -> one
            mod10 in 2..4 && mod100 !in 12..14 -> few
            else -> many
        }
    }

    fun format(count: Int, one: String, few: String, many: String): String =
        "$count ${form(count, one, few, many)}"
}
