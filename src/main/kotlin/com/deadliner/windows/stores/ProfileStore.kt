package com.deadliner.windows.stores

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.deadliner.db.DeadlinerDatabase
import com.deadliner.domain.account.UserProfile
import com.deadliner.domain.account.UserTier
import com.deadliner.platform.PlatformIdentity
import com.deadliner.windows.core.AtomicFiles
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.core.trimSwift
import com.deadliner.windows.i18n.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.text.BreakIterator
import java.util.UUID

/** Core 保存同步资料；头像字节只在本机。调用方通过 CoreDispatchers.db 串行读写。 */
class ProfileStore(private val database: DeadlinerDatabase, private val avatarDirectory: Path) {
    private val _nickname = MutableStateFlow("")
    val nickname: StateFlow<String> = _nickname.asStateFlow()
    private val _avatar = MutableStateFlow<ImageBitmap?>(null)
    val avatar: StateFlow<ImageBitmap?> = _avatar.asStateFlow()
    private var loadedAvatarName: String? = null

    fun refresh() {
        val profile = current()
        _nickname.value = profile?.nickname.orEmpty()
        val name = profile?.avatarFileName
        // 同步只携带文件名。拒绝路径、盘符和符号链接，其他设备的文件名不会越过 avatars 目录。
        val cached = loadedAvatarName == name
        loadedAvatarName = name
        _avatar.value = if (name.isNullOrBlank() || name in listOf(".", "..") ||
            name.any { it == '/' || it == '\\' || it == ':' || it == '\u0000' }) null
        else try {
            val file = avatarDirectory.resolve(name)
            when {
                !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) -> null
                cached && _avatar.value != null -> _avatar.value
                else -> Image.makeFromEncoded(Files.readAllBytes(file)).use { it.toComposeImageBitmap() }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun setNickname(value: String) = save { it.copy(nickname = value.trimSwift()) }

    fun setAvatar(path: Path) {
        val bytes = try {
            Image.makeFromEncoded(Files.readAllBytes(path)).use { image ->
                val side = minOf(image.width, image.height).toFloat()
                require(side > 0)
                val source = Rect.makeXYWH((image.width - side) / 2f, (image.height - side) / 2f, side, side)
                Surface.makeRasterN32Premul(AVATAR_PIXELS, AVATAR_PIXELS).use { surface ->
                    val target = Rect.makeWH(AVATAR_PIXELS.toFloat(), AVATAR_PIXELS.toFloat())
                    surface.canvas.drawImageRect(image, source, target, SamplingMode.LINEAR, null, true)
                    surface.makeImageSnapshot().use { it.encodeToData(EncodedImageFormat.PNG)?.use { data -> data.bytes } }
                }
            } ?: throw ProfileException()
        } catch (_: Exception) {
            throw ProfileException()
        }
        Files.createDirectories(avatarDirectory)
        val file = avatarDirectory.resolve("avatar-" + UUID.randomUUID() + ".png")
        AtomicFiles.write(file, bytes)
        try {
            save { it.copy(avatarFileName = file.fileName.toString()) }
        } catch (e: Exception) {
            // 只有本次尚未绑定的新头像可清理。以前绑定过的文件保留，和 Mac 一致。
            if (current()?.avatarFileName != file.fileName.toString()) Files.deleteIfExists(file)
            throw e
        }
    }

    fun removeAvatar() = save { it.copy(avatarFileName = null) }

    private fun current(): UserProfile? =
        database.profiles.list().filter { !it.isDeleted }.minByOrNull { it.createdAt }

    private fun save(change: (UserProfile) -> UserProfile) {
        val now = CoreTimestamps.instant()
        val previous = current()
        val profile = previous ?: UserProfile(PlatformIdentity.newId(), "", null, UserTier.FREE, now, now, false)
        val updated = change(profile).copy(updatedAt = now, isDeleted = false)
        if (previous == null) database.profiles.create(updated) else database.profiles.update(updated)
        refresh()
    }

    class ProfileException(override val message: String = tr("无法读取这张图片")) : Exception(message)

    companion object {
        const val AVATAR_PIXELS = 512

        fun displayName(nickname: String): String = nickname.ifEmpty { "Deadliner" }

        fun initial(nickname: String): String {
            if (nickname.isEmpty()) return "D"
            val it = BreakIterator.getCharacterInstance().apply { setText(nickname) }
            return nickname.substring(0, it.next()).uppercase()
        }
    }
}

