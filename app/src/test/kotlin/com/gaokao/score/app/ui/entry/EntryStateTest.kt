package com.gaokao.score.app.ui.entry

import org.junit.Assert.assertTrue
import org.junit.Test

/** 把 EntryStateSpec 包成 JUnit 用例：CI 里 `./gradlew :app:testDebugUnitTest` 会跑。 */
public class EntryStateTest {

    @Test
    public fun entryStateMachine() {
        val failures = EntryStateSpec.runAll()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
