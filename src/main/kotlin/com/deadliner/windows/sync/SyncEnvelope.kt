package com.deadliner.windows.sync

import com.deadliner.windows.i18n.tr
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.intOrNull
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path

/**
 * A 200 response may be a login page or an error document. Check only the sync envelope,
 * before publishing the original bytes. Core owns the schema, migration and merge.
 * Unknown fields (especially snapshot rows and change payloads) are skipped while streaming.
 */
internal object SyncEnvelope {
    private val reader = Json { ignoreUnknownKeys = true }

    // Identity distinguishes absent fields from an explicit null, zero or empty array.
    private val absent = JsonPrimitive("absent")
    private val noChanges = emptyList<Change>()

    @Serializable
    private class Snapshot(val format_version: JsonElement = absent)

    @Serializable
    private class Change

    @Serializable
    private class Envelope(
        val formatVersion: JsonElement = absent,
        val snapshot: Snapshot? = null,
        val changes: List<Change> = noChanges,
        val error: JsonElement = absent,
    )

    private fun JsonElement.supportedVersion() =
        this === absent || (this is JsonPrimitive && !isString && intOrNull in 3..6)

    @OptIn(ExperimentalSerializationApi::class)
    fun validate(path: Path) {
        val valid = try {
            // Validate UTF-8 even in unknown fields that the schema decoder will not materialize.
            Files.newBufferedReader(path).use { input ->
                val buffer = CharArray(8192)
                while (input.read(buffer) >= 0) Unit
            }
            val envelope = Files.newInputStream(path).buffered().use { input ->
                input.mark(3)
                if (input.read() != 0xef || input.read() != 0xbb || input.read() != 0xbf) input.reset()
                reader.decodeFromStream<Envelope>(input)
            }
            envelope.error === absent && envelope.formatVersion.supportedVersion() &&
                envelope.snapshot?.format_version?.supportedVersion() != false &&
                (envelope.formatVersion !== absent || envelope.snapshot != null || envelope.changes !== noChanges)
        } catch (_: CharacterCodingException) {
            false
        } catch (_: IllegalArgumentException) {
            // Parsing exceptions can include fragments of the response. Do not expose them.
            false
        }
        if (!valid) throw SyncSettingsException(tr("sync.invalidRemote"))
    }
}
