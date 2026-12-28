package com.deadliner.windows.dev

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Full check windows-native-packaging/5: the smoke test only ever writes into an explicitly isolated data folder. */
class CoreSmokeTest {
    @Test fun refusesToRunWithoutAnIsolatedDataFolder() {
        assertFailsWith<IllegalStateException> { smokeRoot(emptyMap()) }
        assertFailsWith<IllegalStateException> { smokeRoot(mapOf("DEADLINER_DATA_DIR" to "  ")) }
        val dir = Path.of(System.getenv("DEADLINER_DATA_DIR")).resolve("core-smoke")
        assertEquals(dir.toAbsolutePath(), smokeRoot(mapOf("DEADLINER_DATA_DIR" to dir.toString())))
    }
}
