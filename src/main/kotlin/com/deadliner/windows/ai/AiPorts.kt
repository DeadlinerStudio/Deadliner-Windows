package com.deadliner.windows.ai

/**
 * AI 服务接触外界的口子（同步的是 [com.deadliner.windows.sync.SyncPorts]，规则相同）：月度洞察的生成、配置弹窗的「测试连接」。
 * [com.deadliner.windows.app.AppModel] 和所有测试默认用 [refusing]，只有 `Main.kt` 传 [production]；不探测「是不是在测试」。
 */
class AiPorts(
    /** 月度洞察的生成（`MonthlyInsightStore`）。 */
    val generator: MonthlyAnalysisGenerator,
    /** 「测试连接」（[MonthlyInsightSettings.probe] 的 `transport`）。 */
    val probe: ProbeTransport,
) {
    companion object {
        /** 不连网络：生成按失败处理，「测试连接」显示「请求失败：…」。 */
        fun refusing(): AiPorts = AiPorts(
            generator = MonthlyAnalysisGenerator.Unavailable,
            probe = { _, _, _, _ -> error("Network access is refused: pass AiPorts.production() or a fake") },
        )

        /** 真实的网络。 */
        fun production(): AiPorts = AiPorts(generator = KeySafeMonthlyAnalysisGenerator(MonthlyAnalysisGenerator.Lifi), probe = JdkProbeTransport)
    }
}
