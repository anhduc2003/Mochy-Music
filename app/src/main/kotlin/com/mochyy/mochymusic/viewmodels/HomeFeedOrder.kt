// HomeFeedOrder.kt

package com.mochyy.mochymusic.viewmodels

import com.mochyy.mochymusic.module.catalog.HomePage
import com.mochyy.mochymusic.module.catalog.SongItem
import com.mochyy.mochymusic.module.catalog.CatalogItem

/**
 * The shelves in the order Home shows them when the app is running on Vietnam's feed: the ones
 * showing Vietnamese music first, and a fresh order within each group every time.
 *
 * YouTube answers the same account in the same region with the same page, so a Home built straight
 * from that answer looks frozen from one launch to the next. Shuffling here is what makes opening
 * the app feel like the real YouTube again, and the Vietnamese-first split is what keeps the
 * Vietnamese shelves from sitting under a wall of international ones.
 */
internal fun orderHomeSections(sections: List<HomePage.Section>): List<HomePage.Section> {
    if (sections.size < 2) return sections
    val (vietnamese, rest) = sections.partition { it.readsVietnamese() }
    return vietnamese.shuffled() + rest.shuffled()
}

/** a shelf counts as Vietnamese when at least half of what it shows is */
private fun HomePage.Section.readsVietnamese(): Boolean {
    if (items.isEmpty()) return false
    return items.count { it.readsVietnamese() } * 2 >= items.size
}

private fun CatalogItem.readsVietnamese(): Boolean =
    looksVietnamese(title) || (this as? SongItem)?.artists?.any { looksVietnamese(it.name) } == true

/**
 * The letters only Vietnamese writes: đ, ơ, ư, ă and the vowels carrying a dot below or a hook
 * above. Plain Latin titles with no diacritics at all don't count — an English song and a
 * Vietnamese one typed without accents read the same, so they're left where YouTube put them.
 */
private val VietnameseLetters =
    Regex("[đĐơƠưƯăĂạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]")

internal fun looksVietnamese(text: String): Boolean = VietnameseLetters.containsMatchIn(text)

/**
 * The Vietnamese shelves Home leads with on Vietnam's feed, each asked for by its own name. These
 * are asked for as searches because nothing else comes back Vietnamese reliably: the recommendation
 * feed follows the account, and the charts page follows the network rather than the region.
 */
internal val VietnamShelfTitles = listOf("Nhạc Việt", "V-Pop", "Nhạc trẻ")
