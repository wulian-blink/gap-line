package com.gaokao.score.core

/**
 * 离线校验入口：无需 Gradle / Android SDK，直接
 * `kotlinc main+test 源码 -include-runtime -d verify.jar && java -jar verify.jar`。
 */
public object VerifyMain {
    @JvmStatic
    public fun main(args: Array<String>) {
        val failures = CoreSpec.runAll()
        if (failures.isEmpty()) {
            println("ALL CHECKS PASSED")
        } else {
            println("FAILED (" + failures.size + "):")
            failures.forEach { println("  - " + it) }
            kotlin.system.exitProcess(1)
        }
    }
}
