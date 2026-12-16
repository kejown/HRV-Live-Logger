package com.rrlogger.hrv

/**
 * HRV 专业名词的通俗解释。
 *
 * 面向不懂医学指标的普通用户：每个词条一句话说清"是什么 / 怎么看"，
 * 并明确这些指标只作趋势参考、不能替代医疗诊断。
 */
data class GlossaryEntry(
    val term: String,
    val plainName: String,
    val explanation: String
)

object HrvGlossary {

    val entries: List<GlossaryEntry> = listOf(
        GlossaryEntry(
            term = "HRV",
            plainName = "心率变异性",
            explanation = "两次心跳之间的时间间隔并不是完全一样的，这种细微变化的程度就是 HRV。" +
                "一般来说，变化越丰富说明身体越放松、恢复越好；同一个人看长期趋势比看单次数值更有意义。"
        ),
        GlossaryEntry(
            term = "Mean RR",
            plainName = "平均心跳间隔",
            explanation = "相邻两次心跳之间平均隔了多少毫秒。心跳越快，这个数越小（比如 1000ms ≈ 60 次/分钟）。"
        ),
        GlossaryEntry(
            term = "SDNN",
            plainName = "间隔波动程度",
            explanation = "整段记录里，心跳间隔整体起伏有多大，反映身体的整体调节能力。" +
                "记录时间长短会影响它，适合比较同样时长的记录。"
        ),
        GlossaryEntry(
            term = "RMSSD",
            plainName = "相邻跳动差异",
            explanation = "逐拍比较每一次心跳间隔和上一次差多少，常用来观察休息和恢复状态。" +
                "睡眠好、放松时通常更高；刚运动完、疲劳或紧张时可能偏低。"
        ),
        GlossaryEntry(
            term = "pNN50",
            plainName = "大幅波动占比",
            explanation = "相邻两次心跳间隔相差超过 50 毫秒的比例（%）。数字越高，通常说明心跳节奏更有弹性、更放松。"
        ),
        GlossaryEntry(
            term = "SD1 / SD2",
            plainName = "散点图短轴 / 长轴",
            explanation = "把相邻心跳间隔画成散点图后，短轴方向的分散（SD1）反映瞬间变化，长轴方向（SD2）反映整体变化。" +
                "SD1 和 RMSSD 关系密切，SD2 更像 SDNN。"
        ),
        GlossaryEntry(
            term = "CVNN",
            plainName = "相对波动",
            explanation = "把 SDNN 除以平均心跳间隔得到的百分比。方便在不同平均心率之间做比较。"
        ),
        GlossaryEntry(
            term = "疑似伪影",
            plainName = "异常跳动次数",
            explanation = "相邻两次心跳间隔突然变化超过 35% 的拍数。常见原因：电极松动、漏拍、身体晃动或胸带接触不良。" +
                "我们只统计不删除，数据仍会原样保存。"
        ),
        GlossaryEntry(
            term = "样本数 n",
            plainName = "参与计算的拍数",
            explanation = "参与这次计算的相邻心跳数量。样本太少时（少于 20 拍）结果波动很大，所以只显示\"样本不足\"，不给出结论。"
        )
    )

    /** 给弹窗用的纯文本，每个词条之间空一行。 */
    fun dialogText(): String = buildString {
        for (e in entries) {
            if (isNotEmpty()) append("\n\n")
            append(e.term).append("（").append(e.plainName).append("）\n")
            append(e.explanation)
        }
        append("\n\n以上说明仅用于帮助理解，不构成医疗建议。")
    }
}
