package com.gaokao.score.app.data

/** 离线入口：没有 Gradle / Android SDK 时用 tools/datacheck/check.sh 直接跑。 */
public object DataCheck {
    @JvmStatic
    public fun main(args: Array<String>) {
        val failures = DataSpec.runAll()
        if (failures.isEmpty()) {
            println("ALL DATA CHECKS PASSED")
        } else {
            println("FAILED (${failures.size}):")
            failures.forEach { println("  - $it") }
            kotlin.system.exitProcess(1)
        }
    }
}
