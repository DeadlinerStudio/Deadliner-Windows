package com.deadliner.windows.ai

import com.deadliner.domain.ai.AiMonthlyAnalysis
import com.deadliner.domain.ai.model.AIConfig
import com.deadliner.lifi.llm.KtorLlmClient
import com.deadliner.lifi.utility.AiUtilityService

/**
 * 月度洞察的生成端口（Mac 经 Core appleMain 的 `AppleMonthlyInsightBridge`，`AppleMonthlyInsightBridge.kt:18-31`；
 * JVM jar 里没有这个桥）。`Main.kt` 经 [AiPorts.production] 传 [Lifi]（决定 A1 = a；gaps §0-5：05 现在就接真的 Lifi），
 * `AppModel` 默认是 [Unavailable]，测试也可以注入替身，不连网络。
 *
 * 实现可以挂起、可以抛任何异常：`MonthlyInsightStore` 在 IO 线程上调用，异常一律按「月度分析失败，请检查配置或稍后重试」处理。
 */
fun interface MonthlyAnalysisGenerator {
    /** [month] 为 `yyyy-MM`；[metrics] 是固定中文的指标模板；[titles] 是该月完成的全部任务标题（不截断）。 */
    suspend fun generate(config: AIConfig, month: String, metrics: String, titles: List<String>): AiMonthlyAnalysis

    /**
     * Core Lifi 的实现（照桥的写法）：每次生成新建 `KtorLlmClient`、用完关闭；语言参数写死 `"zh-CN"`（桥里也是写死的，
     * 不取 `config.preferredLanguage`；A29 = a）。
     */
    object Lifi : MonthlyAnalysisGenerator {
        override suspend fun generate(config: AIConfig, month: String, metrics: String, titles: List<String>): AiMonthlyAnalysis {
            val client = KtorLlmClient(config)
            try {
                return AiUtilityService(config, client).generateMonthlyAnalysis(month, metrics, titles, "zh-CN")
            } finally {
                client.close()
            }
        }
    }

    /** 不可用时的替身：直接失败（`MonthlyInsightStore` 和 [AiPorts.refusing] 的缺省；只有已经配置好 AI 服务时才会走到这里）。 */
    object Unavailable : MonthlyAnalysisGenerator {
        override suspend fun generate(config: AIConfig, month: String, metrics: String, titles: List<String>): AiMonthlyAnalysis =
            throw UnsupportedOperationException("monthly analysis generator unavailable")
    }
}
