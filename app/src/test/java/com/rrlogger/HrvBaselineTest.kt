package com.rrlogger

import com.rrlogger.hrv.HrvBaselineCalculator
import com.rrlogger.hrv.HrvLevel
import com.rrlogger.hrv.HrvMetrics
import com.rrlogger.hrv.SessionHrvPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 个人基线评估规则。
 *
 * 关键规则只用纯函数测：同类标签、至少 3 次历史、最近 10 次中位数、
 * 低于 75% / 高于 140% 阈值、伪影与样本不足时不轻易下结论。
 */
class HrvBaselineTest {

    private fun metrics(
        rmssd: Double,
        sdnn: Double = rmssd * 1.2,
        samples: Int = 60,
        artifacts: Int = 0
    ) = HrvMetrics(
        samples = samples,
        meanRrMs = 1000.0,
        meanHrBpm = 60.0,
        sdnnMs = sdnn,
        rmssdMs = rmssd,
        pnn50Percent = 10.0,
        cvnnPercent = sdnn / 1000.0 * 100.0,
        sd1Ms = rmssd * 0.7071,
        sd2Ms = sdnn,
        artifactBeats = artifacts
    )

    private fun point(
        id: Long,
        rmssd: Double,
        label: String = "REST",
        start: Long = id,
        sdnn: Double = rmssd * 1.2,
        samples: Int = 60,
        artifacts: Int = 0
    ) = SessionHrvPoint(
        sessionId = id,
        label = label,
        startTime = start,
        metrics = metrics(rmssd, sdnn, samples, artifacts)
    )

    @Test
    fun `fewer than three comparable sessions means no baseline`() {
        val target = point(1, 42.0)
        val history = listOf(point(2, 40.0), point(3, 44.0))
        val a = HrvBaselineCalculator.assess(target, history)
        assertEquals(HrvLevel.NO_BASELINE, a.level)
        assertNull(a.baseline)
        assertNull(a.deltaPercent)
        assertEquals(2, a.priorSessions)
    }

    @Test
    fun `target itself, other labels, and unreliable sessions are excluded`() {
        val target = point(1, 42.0)
        val history = listOf(
            point(1, 42.0),               // 自己
            point(2, 40.0, label = "ACTIVE"),
            point(3, 40.0, samples = 19), // 样本不足
            point(4, 41.0)
        )
        val a = HrvBaselineCalculator.assess(target, history)
        assertEquals(HrvLevel.NO_BASELINE, a.level)
        assertEquals(1, a.priorSessions)
    }

    @Test
    fun `baseline uses median of the most recent ten comparable sessions`() {
        val target = point(1, 30.0, start = 999L)
        val old = listOf(point(50, 1000.0, start = 1), point(51, 1000.0, start = 2))
        val recent = (0 until 10).map { i -> point(100L + i, 20.0 + i * 2.0, start = 100L + i) }
        val history = old + recent
        val a = HrvBaselineCalculator.assess(target, history)
        assertNotNull(a.baseline)
        assertEquals(10, a.baseline!!.sessions)
        // 20..38 的中位数 = (28 + 30) / 2 = 29
        assertEquals(29.0, a.baseline!!.medianRmssdMs, 1e-9)
    }

    @Test
    fun `within range is normal`() {
        val target = point(1, 45.0)
        val history = listOf(point(2, 40.0), point(3, 42.0), point(4, 44.0))
        val a = HrvBaselineCalculator.assess(target, history)
        assertEquals(HrvLevel.NORMAL, a.level)
        assertEquals(42.0, a.baseline!!.medianRmssdMs, 1e-9)
        assertTrue(a.deltaPercent!! > 0.0)
    }

    @Test
    fun `low threshold is seventy five percent of baseline`() {
        val history = listOf(point(2, 40.0), point(3, 40.0), point(4, 40.0))
        val low = HrvBaselineCalculator.assess(point(1, 30.0), history)
        assertEquals(HrvLevel.LOW, low.level)
        assertEquals(-25.0, low.deltaPercent!!, 1e-9)

        val normal = HrvBaselineCalculator.assess(point(1, 30.2), history)
        assertEquals(HrvLevel.NORMAL, normal.level)
    }

    @Test
    fun `high threshold is one hundred forty percent of baseline`() {
        val history = listOf(point(2, 40.0), point(3, 40.0), point(4, 40.0))
        val high = HrvBaselineCalculator.assess(point(1, 56.0), history)
        assertEquals(HrvLevel.HIGH, high.level)
        assertEquals(40.0, high.deltaPercent!!, 1e-9)

        val normal = HrvBaselineCalculator.assess(point(1, 55.8), history)
        assertEquals(HrvLevel.NORMAL, normal.level)
    }

    @Test
    fun `artifact ratio above ten percent or unreliable samples suppress conclusions`() {
        val history = listOf(point(2, 40.0), point(3, 40.0), point(4, 40.0))

        // 6 / 59 = 10.17% > 10%
        val noisy = HrvBaselineCalculator.assess(point(1, 30.0, artifacts = 6), history)
        assertEquals(HrvLevel.POOR_QUALITY, noisy.level)
        // 基线仍带出来，方便界面显示参考
        assertNotNull(noisy.baseline)

        // 5 / 59 = 8.47% 不触发
        val clean = HrvBaselineCalculator.assess(point(1, 30.0, artifacts = 5), history)
        assertEquals(HrvLevel.LOW, clean.level)

        // 样本不足：19 拍 → 直接 poor quality
        val few = HrvBaselineCalculator.assess(point(1, 30.0, samples = 19), history)
        assertEquals(HrvLevel.POOR_QUALITY, few.level)
    }

    @Test
    fun `unreliable target with no baseline history is poor quality first`() {
        val a = HrvBaselineCalculator.assess(
            point(1, 30.0, samples = 10),
            emptyList()
        )
        assertEquals(HrvLevel.POOR_QUALITY, a.level)
        assertNull(a.baseline)
    }
}
