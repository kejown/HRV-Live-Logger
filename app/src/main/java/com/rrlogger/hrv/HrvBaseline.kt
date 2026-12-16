package com.rrlogger.hrv

/** 一次会话的 HRV 快照，用于建立个人基线。 */
data class SessionHrvPoint(
    val sessionId: Long,
    val label: String,
    val startTime: Long,
    val metrics: HrvMetrics
)

/** 个人基线：最近若干次同类、可靠会话的 RMSSD / SDNN 中位数。 */
data class PersonalBaseline(
    val sessions: Int,
    val medianRmssdMs: Double,
    val medianSdnnMs: Double
)

enum class HrvLevel {
    /** 同类记录不足，还未建立基线 */
    NO_BASELINE,
    /** 本次数据质量差（伪影多 / 样本不足），不给提醒结论 */
    POOR_QUALITY,
    /** 明显低于个人基线 */
    LOW,
    /** 在个人基线附近 */
    NORMAL,
    /** 明显高于个人基线 */
    HIGH
}

data class HrvAssessment(
    val level: HrvLevel,
    val targetRmssdMs: Double,
    val samples: Int,
    val artifactRatio: Double,
    val baseline: PersonalBaseline?,
    /** 同类可靠历史会话数量（最多 BASELINE_WINDOW 个） */
    val priorSessions: Int,
    /** (本次 RMSSD - 基线 RMSSD) / 基线 RMSSD × 100，基线缺失时为 null */
    val deltaPercent: Double?
)

/**
 * 基于个人历史会话的比较（不是人群常模，也不做绝对评分）。
 *
 * 规则：
 *  - 只看**同标签**（REST/ACTIVE/EXERCISE/自定义）的已结束会话，避免把运动和静息混在一起；
 *  - 取最近 [BASELINE_WINDOW] 次可靠会话的 RMSSD / SDNN 中位数作为个人基线；
 *  - 至少需要 [MIN_BASELINE_SESSIONS] 次历史会话才给结论，否则显示"基线建立中"；
 *  - RMSSD 低于基线 [LOW_RATIO]（默认 75%）提示偏低；高于 [HIGH_RATIO]（140%）提示偏高；
 *  - 本次伪影占比超过 [MAX_ARTIFACT_RATIO] 或样本不足时，只提示数据质量，不给恢复结论；
 *  - 只是趋势参考，不替代医疗诊断。
 */
object HrvBaselineCalculator {

    const val MIN_BASELINE_SESSIONS = 3
    const val BASELINE_WINDOW = 10
    const val LOW_RATIO = 0.75
    const val HIGH_RATIO = 1.40
    const val MAX_ARTIFACT_RATIO = 0.10

    fun assess(target: SessionHrvPoint, history: List<SessionHrvPoint>): HrvAssessment {
        val comparable = history
            .filter { it.sessionId != target.sessionId && it.label == target.label && it.metrics.reliable }
            .sortedByDescending { it.startTime }
            .take(BASELINE_WINDOW)

        val artifactRatio = if (target.metrics.samples > 1) {
            target.metrics.artifactBeats.toDouble() / (target.metrics.samples - 1)
        } else 0.0

        val baseline = if (comparable.size >= MIN_BASELINE_SESSIONS) {
            PersonalBaseline(
                sessions = comparable.size,
                medianRmssdMs = median(comparable.map { it.metrics.rmssdMs }),
                medianSdnnMs = median(comparable.map { it.metrics.sdnnMs })
            )
        } else null

        val deltaPercent = baseline?.let { b ->
            if (b.medianRmssdMs > 0.0) {
                (target.metrics.rmssdMs - b.medianRmssdMs) / b.medianRmssdMs * 100.0
            } else null
        }

        val level = when {
            !target.metrics.reliable || artifactRatio > MAX_ARTIFACT_RATIO -> HrvLevel.POOR_QUALITY
            baseline == null -> HrvLevel.NO_BASELINE
            deltaPercent != null && deltaPercent <= (LOW_RATIO - 1.0) * 100.0 -> HrvLevel.LOW
            deltaPercent != null && deltaPercent >= (HIGH_RATIO - 1.0) * 100.0 -> HrvLevel.HIGH
            else -> HrvLevel.NORMAL
        }

        return HrvAssessment(
            level = level,
            targetRmssdMs = target.metrics.rmssdMs,
            samples = target.metrics.samples,
            artifactRatio = artifactRatio,
            baseline = baseline,
            priorSessions = comparable.size,
            deltaPercent = deltaPercent
        )
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val n = sorted.size
        return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0
    }
}
