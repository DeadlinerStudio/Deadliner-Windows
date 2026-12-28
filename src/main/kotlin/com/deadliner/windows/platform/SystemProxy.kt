package com.deadliner.windows.platform

/**
 * 网络请求跟随系统代理（审查修复）。Mac 的连接测试走 `URLSession.shared`（MonthlyInsightStore.swift:115-121），月度洞察走
 * Ktor 的 Darwin 引擎（`AppleMonthlyInsightBridge.kt:22`），两者都自动用 macOS 的系统代理。
 * Windows 上连接测试是 JDK `HttpClient`（[com.deadliner.windows.ai.JdkProbeTransport]），洞察是 Core 的 `KtorLlmClient`
 * （ktor-client-okhttp），都按 `ProxySelector.getDefault()` 选代理；JDK 的 `DefaultProxySelector` 只有在
 * `java.net.useSystemProxies=true` 时才读 Windows 的系统（WinINET）代理，而且只在类初始化时读一次。
 *
 * 所以 [enable] 必须是 `main()` 的第一句，在任何 `java.net` 类初始化之前（`Main.kt` 的 `// region 05`）。
 * 启动参数里显式给了 `-Djava.net.useSystemProxies=…` 时不覆盖。打包时也可以由构建负责人把 `-Djava.net.useSystemProxies=true`
 * 加进启动器的 JVM 参数，两者效果相同。
 */
object SystemProxy {
    const val PROPERTY = "java.net.useSystemProxies"

    /** 没有显式设置时打开「使用系统代理」；返回调用后属性是否为 true。 */
    fun enable(): Boolean {
        if (System.getProperty(PROPERTY) == null) System.setProperty(PROPERTY, "true")
        return System.getProperty(PROPERTY).equals("true", ignoreCase = true)
    }
}
