package design.youcancallmeben.widgetkit

import kotlin.coroutines.cancellation.CancellationException

/** Runs [action] and ignores its failure: presentation and history cannot veto what a tap does. */
suspend fun bestEffort(action: suspend () -> Unit) {
    try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
