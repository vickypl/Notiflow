package com.notiflow.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VipBypassMatcherTest {

    @Test
    fun `matches OTP formats while rejecting false-positive substrings like footpath`() {
        val keywords = listOf("OTP")

        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Bank Alert", "Your OTP is 482910")))
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("OTP:482910 for login")))
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Use OTP482910 within 5 min")))
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("[otp] 918273")))

        assertFalse(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Walking along the footpath today")))
    }

    @Test
    fun `matches short contact names and acronyms without false positives inside everyday words`() {
        val keywords = listOf("Mom", "HR", "PIN", "911")

        // Valid VIP matches
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Mom ❤️", "Are you home yet?")))
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Call from Mom (Mobile)")))
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("[HR] Benefits enrollment closes today")))
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Your one-time PIN is 7731")))
        assertTrue(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Emergency 911 dispatch alert")))

        // Common English words containing those short substrings must NOT bypass
        assertFalse(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Instagram", "Wait a moment! New reel posted")))
        assertFalse(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Slack", "Three threads came through today")))
        assertFalse(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Amazon", "Holiday shopping deals are dropping")))
        assertFalse(VipBypassMatcher.matchesAnyKeyword(keywords, listOf("Amazon", "Order #89114 has shipped")))
    }

    @Test
    fun `matches multi-word phrases and longer keywords case-insensitively across line breaks`() {
        val keywords = listOf("verification code", "Urgent", "Boss")

        assertTrue(
            VipBypassMatcher.matchesAnyKeyword(
                keywords,
                listOf("Google", "Your Google\nverification   code is G-582910")
            )
        )
        assertTrue(
            VipBypassMatcher.matchesAnyKeyword(
                keywords,
                listOf("PagerDuty", "[URGENT] Production latency spike")
            )
        )
        assertTrue(
            VipBypassMatcher.matchesAnyKeyword(
                keywords,
                listOf("Slack", "Need your review urgently before 5 PM")
            )
        )
        assertTrue(
            VipBypassMatcher.matchesAnyKeyword(
                keywords,
                listOf("Boss (Work)", "Can you hop on a quick call?")
            )
        )
    }

    @Test
    fun `parseInputKeywords and storage serialization deduplicate case-insensitively and preserve special characters`() {
        val parsed = VipBypassMatcher.parseInputKeywords(
            "  OTP , mom, Verification   code ; otp\nBoss (Work) | VIP  "
        )
        assertEquals(
            listOf("OTP", "mom", "Verification code", "Boss (Work) | VIP"),
            parsed
        )

        val serialized = VipBypassMatcher.serializeForStorage(parsed)
        val restored = VipBypassMatcher.deserializeFromStorage(serialized)
        assertEquals(parsed, restored)
    }

    @Test
    fun `empty keywords or blank notification texts never match`() {
        assertFalse(VipBypassMatcher.matchesAnyKeyword(emptyList(), listOf("Urgent OTP from Mom")))
        assertFalse(VipBypassMatcher.matchesAnyKeyword(listOf("OTP", "Mom"), emptyList()))
        assertFalse(VipBypassMatcher.matchesAnyKeyword(listOf("OTP"), listOf("   ", "\n")))
    }
}
