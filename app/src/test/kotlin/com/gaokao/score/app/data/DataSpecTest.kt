package com.gaokao.score.app.data

import org.junit.Assert.assertTrue
import org.junit.Test

/** 把 DataSpec 包成 JUnit 用例：CI 里 `./gradlew :app:testDebugUnitTest` 会跑。 */
public class DataSpecTest {

    @Test
    public fun appDataLayer() {
        val failures = DataSpec.runAll()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
