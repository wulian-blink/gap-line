package com.gaokao.score.app.ui

import kotlinx.coroutines.CancellationException

/**
 * 与 runCatching 相同，但不吞掉协程取消。
 *
 * 保存/导入失败可以显示错误，取消（用户离开页面、切换任务）必须继续向上抛，
 * 否则协程会被当成“正常失败”继续跑后面的代码，甚至弹出一条假的“保存失败”。
 */
internal suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Throwable) {
    Result.failure(error)
}
