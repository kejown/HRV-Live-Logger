package com.rrlogger

import com.rrlogger.hrv.HrvGlossary
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 指标解释的完整性：界面上出现的每个缩写都要有通俗解释。
 */
class HrvGlossaryTest {

    private val expectedTerms = listOf(
        "HRV", "Mean RR", "SDNN", "RMSSD", "pNN50", "SD1 / SD2", "CVNN", "疑似伪影", "样本数 n"
    )

    @Test
    fun `every displayed metric has a glossary entry`() {
        val terms = HrvGlossary.entries.map { it.term }
        for (term in expectedTerms) {
            assertTrue("missing glossary entry for $term", terms.contains(term))
        }
    }

    @Test
    fun `every entry has a plain name and a meaningful explanation`() {
        for (e in HrvGlossary.entries) {
            assertTrue("empty plain name for ${e.term}", e.plainName.isNotBlank())
            assertTrue("short explanation for ${e.term}", e.explanation.length >= 20)
        }
    }

    @Test
    fun `dialog text lists all terms and keeps the non-medical note`() {
        val text = HrvGlossary.dialogText()
        for (term in expectedTerms) {
            assertTrue("dialog text missing $term", text.contains(term))
        }
        assertTrue(text.contains("不构成医疗建议"))
    }
}
