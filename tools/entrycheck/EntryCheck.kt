package com.gaokao.score.app.ui.entry

/**
 * 离线入口：没有 Gradle / Android SDK 时用 tools/entrycheck/check.sh 直接跑。
 * 断言本体在 EntryStateSpec（和 CI 里的 JUnit 用例共用同一份）。
 */
public object EntryCheck {
    @JvmStatic
    public fun main(args: Array<String>) {
        val failures = EntryStateSpec.runAll()
        if (failures.isEmpty()) {
            println("ALL ENTRY CHECKS PASSED")
        } else {
            println("FAILED (" + failures.size + "):")
            failures.forEach { println("  - " + it) }
            kotlin.system.exitProcess(1)
        }
    }
}
