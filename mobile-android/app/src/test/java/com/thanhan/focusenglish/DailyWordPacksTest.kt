package com.thanhan.focusenglish

import com.thanhan.focusenglish.data.DailyWordPacks
import com.thanhan.focusenglish.data.FirestoreSchemaConstraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyWordPacksTest {

    @Test
    fun `offline pack provides 5 bounded valid vocab items per date`() {
        val pack = DailyWordPacks.offlinePackForDate("2026-11-29")
        assertEquals("2026-11-29", pack.dateKey)
        assertEquals(5, pack.words.size)

        val items = DailyWordPacks.toVocabItems(pack, nowEpochSeconds = 1_700_000_000L)
        assertEquals(5, items.size)
        assertEquals(items.map { it.id }.distinct().size, 5)
        items.forEach { item ->
            assertTrue(FirestoreSchemaConstraints.isValidDocumentId(item.id))
            assertTrue(item.word.isNotBlank())
            assertTrue(item.meaning.isNotBlank())
            assertTrue(item.word.length <= FirestoreSchemaConstraints.MAX_WORD_LENGTH)
            assertTrue(item.meaning.length <= FirestoreSchemaConstraints.MAX_MEANING_LENGTH)
            assertEquals(1, item.intervalDays)
        }
    }

    @Test
    fun `packs rotate deterministically across dates`() {
        val day1 = DailyWordPacks.offlinePackForDate("2026-11-29")
        val day2 = DailyWordPacks.offlinePackForDate("2026-11-30")
        assertTrue(day1.words.map { it.slug } != day2.words.map { it.slug })
        assertEquals(day1.words, DailyWordPacks.offlinePackForDate("2026-11-29").words)
    }

    @Test
    fun `all 14 topic packs have clean ids and speech friendly examples`() {
        val topics = DailyWordPacks.allTopicPacks()
        assertEquals(14, topics.size)
        val allSlugs = topics.flatMap { it.words }.map { it.slug }
        assertEquals(70, allSlugs.size)
        assertEquals(70, allSlugs.distinct().size)

        topics.forEach { pack ->
            assertEquals(5, pack.words.size)
            pack.words.forEach { seed ->
                assertTrue(FirestoreSchemaConstraints.isValidDocumentId(DailyWordPacks.buildVocabId(pack.dateKey, seed.slug)))
                assertTrue(seed.phonetic.isNotBlank())
                assertTrue(seed.example.isNotBlank())
                assertTrue("Apostrophe splits tokens in SpeechRecognizer", !seed.example.contains("'"))
            }
        }
    }
}
