package com.deadliner.windows.platform

import com.deadliner.windows.core.AppIdentity
import com.deadliner.windows.core.AppPaths
import java.nio.file.Path
import java.util.UUID

/** 同一数据目录的凭据、通知和快捷方式共用一个稳定身份。未指定目录时沿用正式安装的原始名称。 */
internal class WindowsProfile(directory: Path?) {
    private val root = directory?.toRealPath()
    private val id = root?.let { UUID.nameUUIDFromBytes("${AppIdentity.APP_USER_MODEL_ID}:$it".toByteArray()) }
    private val suffix = id?.toString()?.replace("-", "")

    val appId = if (suffix == null) AppIdentity.APP_USER_MODEL_ID else "${AppIdentity.APP_USER_MODEL_ID}.preview.$suffix"
    val clsid = id?.toString()?.uppercase() ?: WindowsToastActivation.CLSID
    val displayName = if (suffix == null) AppIdentity.DISPLAY_NAME else "${AppIdentity.DISPLAY_NAME} ($suffix)"
    val launchArgument = root?.let(AppPaths::launchArgument)

    /** 没有指定数据目录（正式安装、默认数据目录）。 */
    val isDefault: Boolean get() = root == null

    fun credentialTarget(service: String, account: String): String {
        val target = CredentialStore.target(service, account)
        return if (root == null) target else "$appId/$target"
    }

    companion object {
        // Main 已在取得单实例锁前创建目录。路径解析失败不能退回正式身份。
        val current by lazy { WindowsProfile(AppPaths.customRoot) }
    }
}
