package com.thanhan.focusenglish

import com.thanhan.focusenglish.ai.SpeechAndGoalAssistant
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechPronunciationMatchTest {

    @Test
    fun `scores exact match ignoring case and punctuation as 100`() {
        val score = SpeechAndGoalAssistant.calculatePronunciationMatch(
            expected = "Do NOT procrastinate, today!",
            spoken = "do not procrastinate today"
        )
        assertEquals(100, score)
    }

    @Test
    fun `scores partial overlap accurately`() {
        val score = SpeechAndGoalAssistant.calculatePronunciationMatch(
            expected = "Do not procrastinate today.",
            spoken = "do not procrastinate"
        )
        assertEquals(75, score)
    }

    @Test
    fun `returns zero when expected or spoken is empty or punctuation-only`() {
        assertEquals(0, SpeechAndGoalAssistant.calculatePronunciationMatch("", "hello"))
        assertEquals(0, SpeechAndGoalAssistant.calculatePronunciationMatch("hello", ""))
        assertEquals(0, SpeechAndGoalAssistant.calculatePronunciationMatch("   ", "hello"))
        assertEquals(0, SpeechAndGoalAssistant.calculatePronunciationMatch("hello", "   "))
        assertEquals(0, SpeechAndGoalAssistant.calculatePronunciationMatch("... !?!", "hello"))
        assertEquals(0, SpeechAndGoalAssistant.calculatePronunciationMatch("hello", "--- ???"))
    }

    @Test
    fun `returns zero when there is no word overlap`() {
        val score = SpeechAndGoalAssistant.calculatePronunciationMatch(
            expected = "focus on reading",
            spoken = "sleep all day"
        )
        assertEquals(0, score)
    }

    @Test
    fun `consumes matched tokens once so repeated expected words are not overcounted`() {
        val score = SpeechAndGoalAssistant.calculatePronunciationMatch(
            expected = "go go go",
            spoken = "go"
        )
        assertEquals(33, score)
    }

    @Test
    fun `caps score at 100 when spoken contains extra or repeated words`() {
        val score = SpeechAndGoalAssistant.calculatePronunciationMatch(
            expected = "focus now",
            spoken = "um focus focus please now"
        )
        assertEquals(100, score)
    }

    @Test
    fun `matches alphanumeric tokens and handles out-of-order words`() {
        assertEquals(
            66,
            SpeechAndGoalAssistant.calculatePronunciationMatch(
                expected = "step 1 ready",
                spoken = "step 1"
            )
        )
        assertEquals(
            100,
            SpeechAndGoalAssistant.calculatePronunciationMatch(
                expected = "one two",
                spoken = "two one"
            )
        )
    }
}
