package com.repvitals

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The cards under the main ones on Today. [more]: starts under "Show more". */
enum class Card(val title: String, val more: Boolean = false) {
    FEEL("How you feel"), TONIGHT("Tonight"), ALARM("Silent alarm"), NOTE("Your daily note"), WEEK("Recovery this week"), STORY("Your week in five pages"), BODY("Your body last night"), JOURNAL("Journal"), WATER("Water"),
    HEART("Heart rate since last evening", true), SHAPE("Your day's shape", true), AGE("Biological age", true), ASK("Ask your data", true)
}

/** Your own order for Today. Nothing is ever lost: a card taken off the page waits under "Show more". */
object Cards {
    var order by mutableStateOf(Card.entries.toList()); private set
    var folded by mutableStateOf(Card.entries.filter { it.more }.toSet()); private set
    private fun prefs(c: Context) = c.getSharedPreferences("cards", Context.MODE_PRIVATE)
    /** Cards from a later version slot in at the end; names that no longer exist are dropped. */
    fun read(s: String?): List<Card> = s.orEmpty().split(',').mapNotNull { n -> Card.entries.firstOrNull { it.name == n } }.distinct().let { it + (Card.entries - it.toSet()) }
    fun load(c: Context) { val p = prefs(c); order = read(p.getString("order", null))
        folded = p.getString("folded", null)?.let { s -> val known = p.getString("order", "")!!.split(','); s.split(',').mapNotNull { n -> Card.entries.firstOrNull { it.name == n } }.toSet() + Card.entries.filter { it.more && it.name !in known } } ?: Card.entries.filter { it.more }.toSet() }
    private fun save(c: Context) = prefs(c).edit().putString("order", order.joinToString(",") { it.name }).putString("folded", folded.joinToString(",") { it.name }).apply()
    fun move(c: Context, card: Card, by: Int) { val i = order.indexOf(card); val j = i + by; if (j !in order.indices) return; order = order.toMutableList().apply { removeAt(i); add(j, card) }; save(c) }
    fun fold(c: Context, card: Card) { folded = if (card in folded) folded - card else folded + card; save(c) }
    fun reset(c: Context) { prefs(c).edit().clear().apply(); order = Card.entries.toList(); folded = Card.entries.filter { it.more }.toSet() }
}
