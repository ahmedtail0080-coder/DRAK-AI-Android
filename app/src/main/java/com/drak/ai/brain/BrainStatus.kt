package com.drak.ai.brain

/**
 * What the app may honestly say about DRAK LLM. There is NO silent fallback to a company API:
 * when the private server is not configured or unreachable the state says so and only local
 * deterministic commands (Charter) keep working.
 */
enum class BrainState { NOT_CONFIGURED, UNREACHABLE, READY }

data class BrainStatus(val state: BrainState, val endpointHost: String?, val activeVersion: String?, val detail: String) {
    val canAnswer get() = state == BrainState.READY
}

object BrainStatusResolver {
    /** [reachable] is the result of a real health probe, or null when none was made. */
    fun resolve(endpoint: String?, registry: ModelRegistry, reachable: Boolean?): BrainStatus {
        val host = endpoint?.takeIf { it.isNotBlank() }?.let { runCatching { java.net.URI(it.trim()).host }.getOrNull() }
        val ver = registry.active()?.version
        return when {
            host == null -> BrainStatus(BrainState.NOT_CONFIGURED, null, ver, "لم يُضبط خادم DRAK LLM الخاص بعد")
            ver == null -> BrainStatus(BrainState.NOT_CONFIGURED, host, null, "لا يوجد إصدار معتمد من الأوزان")
            reachable == true -> BrainStatus(BrainState.READY, host, ver, "جاهز")
            else -> BrainStatus(BrainState.UNREACHABLE, host, ver, "الخادم غير متاح الآن")
        }
    }
}
