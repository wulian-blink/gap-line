package com.gaokao.score.core

import org.junit.Assert.assertTrue
import org.junit.Test

/** 把 CoreSpec 包成 JUnit 用例：电脑上 `./gradlew :core:test` 即可跑。 */
public class JUnitCoreSpec {

    @Test
    public fun coreRules() {
        val failures = CoreSpec.runAll()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
