package com.drak.ai.ai

import com.drak.ai.data.KeyStore
import com.drak.ai.data.EventLog
import com.drak.ai.data.ProviderConfig
import com.drak.ai.data.ProviderStore
import com.drak.ai.model.ChatTurn
import com.drak.ai.usage.CallInfo
import com.drak.ai.model.Ids
import com.drak.ai.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.net.URI

private data class DrakServerIdentity(
    val weightsSha256: String,
    val tokenizerSha256: String,
)

enum class ProviderKind(val label: String) {
    OPENAI("OpenAI"), ANTHROPIC("Anthropic"), GEMINI("Google Gemini"), OPENAI_COMPATIBLE("متوافق مع OpenAI")
}

/** General capabilities of the vendor API family. Individual models may differ; DRAK does not assume more. */
data class Capabilities(val tools: Boolean, val images: Boolean, val audio: Boolean, val costTier: Int, val speedTier: Int)

data class ProviderInfo(val config: ProviderConfig, val kind: ProviderKind, val hasKey: Boolean, val caps: Capabilities, val builtIn: Boolean)

/**
 * Provider registry: built-in OpenAI / Anthropic / Gemini plus user-added OpenAI-compatible servers
 * (cloud, self-hosted, local). Model ids are data stored per provider and refreshable from the vendor's
 * model-list endpoint; nothing is hard-wired except the initial suggestions.
 */
class ProviderManager(
    private val keys: KeyStore,
    private val store: ProviderStore,
    private val events: EventLog? = null,
    private val baseUrls: Map<ProviderKind, String> = emptyMap(),   // test hook
    private val accountant: com.drak.ai.usage.UsageAccountant? = null,
    private val audit: com.drak.ai.data.AuditStore? = null,
    private val activeDrakWeightsSha256: () -> String? = { null },
    private val activeDrakTokenizerSha256: () -> String? = { null },
) {
    @Volatile private var testedDrakWeightsSha256: String? = null
    @Volatile private var testedDrakTokenizerSha256: String? = null

    /** Last authenticated checkpoint and tokenizer fingerprints verified in this app process. */
    fun verifiedDRAKWeightsSha256(): String? = testedDrakWeightsSha256
    fun verifiedDRAKTokenizerSha256(): String? = testedDrakTokenizerSha256

    companion object {
        private const val MIN_DRAK_TOKEN_LENGTH = 24
        val DEFAULTS = listOf(
            ProviderConfig(Ids.CHATGPT, ProviderKind.OPENAI.name, "ChatGPT (OpenAI)", "", "gpt-4o-mini", true, null, null, null),
            ProviderConfig(Ids.CLAUDE, ProviderKind.ANTHROPIC.name, "Claude (Anthropic)", "", "claude-sonnet-5-5", true, null, null, null),
            ProviderConfig(Ids.GEMINI, ProviderKind.GEMINI.name, "Gemini (Google)", "", "gemini-3.8-flash", true, null, null, null),
        )
        fun caps(k: ProviderKind) = when (k) {
            ProviderKind.OPENAI -> Capabilities(tools = true, images = true, audio = true, costTier = 1, speedTier = 1)
            ProviderKind.ANTHROPIC -> Capabilities(tools = true, images = true, audio = false, costTier = 2, speedTier = 2)
            ProviderKind.GEMINI -> Capabilities(tools = true, images = true, audio = true, costTier = 1, speedTier = 1)
            ProviderKind.OPENAI_COMPATIBLE -> Capabilities(tools = false, images = false, audio = false, costTier = 1, speedTier = 3)
        }
        /** A self-hosted OpenAI-compatible server on loopback or a private network is not billed by a vendor. */
        fun isLocalEndpoint(kind: ProviderKind, baseUrl: String): Boolean {
            if (kind != ProviderKind.OPENAI_COMPATIBLE) return false
            val host = runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull()?.lowercase() ?: return false
            if (host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host == "::1" || host.endsWith(".local")) return true
            val o = host.split(".").mapNotNull { it.toIntOrNull() }
            return o.size == 4 && (o[0] == 10 || (o[0] == 192 && o[1] == 168) || (o[0] == 172 && o[1] in 16..31))
        }
        /** "http://host:11434/v1/" -> "http://host:11434" (providers append /v1/...). */
        fun normalizeBase(u: String) = u.trim().trimEnd('/').removeSuffix("/v1").trimEnd('/')
    }

    fun ensureSeeded() {
        val have = store.listProviders().map { it.id }.toSet()
        DEFAULTS.filter { it.id !in have }.forEach { store.upsertProvider(it) }
    }

    private fun kindOf(c: ProviderConfig) = ProviderKind.values().firstOrNull { it.name == c.kind } ?: ProviderKind.OPENAI_COMPATIBLE
    private fun isBuiltIn(id: String) = DEFAULTS.any { it.id == id }
    private fun keyOf(c: ProviderConfig): String = when (c.id) {
        Ids.CHATGPT -> keys.openAiKey; Ids.CLAUDE -> keys.anthropicKey; Ids.GEMINI -> keys.geminiKey
        else -> keys.providerKey(c.id)
    }

    fun list(): List<ProviderInfo> {
        ensureSeeded()
        return store.listProviders().map { c ->
            val k = kindOf(c)
            // A self-hosted compatible server may need no key; it is usable once a base URL is set.
            val usable = when {
                c.id == Ids.DRAK -> c.baseUrl.isNotBlank() && keyOf(c).length >= MIN_DRAK_TOKEN_LENGTH
                k == ProviderKind.OPENAI_COMPATIBLE -> c.baseUrl.isNotBlank()
                else -> keyOf(c).isNotBlank()
            }
            ProviderInfo(c, k, usable, caps(k), isBuiltIn(c.id))
        }
    }

    fun info(id: String) = list().firstOrNull { it.config.id == id }
    fun candidates(): List<Candidate> = list().map {
        Candidate(it.config.id, it.config.enabled, it.hasKey, it.caps.tools, it.caps.images, it.caps.costTier, it.caps.speedTier)
    }

    /** A provider that is resolved at call time, so key/model/enabled changes apply immediately. */
    fun live(providerId: String): AiProvider = object : AiProvider {
        override val id: String = providerId
        override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String {
            val info = info(providerId) ?: throw AiException("المزود غير موجود: $providerId")
            if (!info.config.enabled) throw AiException("${info.config.displayName} معطّل")
            if (!info.hasKey) throw AiException("${info.config.displayName}: لا يوجد مفتاح/عنوان مضبوط")
            if (providerId == Ids.DRAK) {
                val activeWeights = activeDrakWeightsSha256()
                val activeTokenizer = activeDrakTokenizerSha256()
                if (activeWeights == null || activeTokenizer == null) {
                    throw AiException("لا يوجد إصدار DRAK نشط ببصمتي الأوزان والـtokenizer؛ لن يُستخدم هذا الخادم للعقل الأساسي.")
                }
                val liveIdentity = try {
                    withTimeout(10_000) { verifyDrakServer(info.config) }
                } catch (e: Exception) {
                    testedDrakWeightsSha256 = null
                    testedDrakTokenizerSha256 = null
                    throw AiException("تعذّر التحقق من هوية أوزان DRAK والـtokenizer قبل الطلب: ${e.message?.take(120) ?: e.javaClass.simpleName}")
                }
                if (!ModelRouter.matchesApprovedModel(
                        activeWeights, liveIdentity.weightsSha256,
                        activeTokenizer, liveIdentity.tokenizerSha256,
                    )
                ) {
                    testedDrakWeightsSha256 = null
                    testedDrakTokenizerSha256 = null
                    throw AiException("بصمتا الأوزان والـtokenizer في الخادم لا تطابقان الإصدار النشط؛ تم حظر الطلب.")
                }
                testedDrakWeightsSha256 = liveIdentity.weightsSha256
                testedDrakTokenizerSha256 = liveIdentity.tokenizerSha256
            }
            // OpenAI-compatible endpoints vary; do not send function schemas until support is verified.
            val supportedTools = tools.takeIf { info.caps.tools }
            return meter(info, build(info)).reply(system, turns, supportedTools)
        }
    }

    /** Every call to a real provider goes through budget checks and usage recording. */
    private fun meter(i: ProviderInfo, p: AiProvider): AiProvider {
        val a = accountant ?: return p
        val c = i.config
        return MeteredProvider(p, a, {
            CallInfo(c.id, c.displayName, i.kind.name, store.getProvider(c.id)?.model ?: c.model, isLocalEndpoint(i.kind, c.baseUrl))
        }, audit)
    }

    /**
     * Authenticated identity probe for the private DRAK checkpoint. A chat response alone is
     * never enough: the server must identify the exact random-init PyTorch format and its digest.
     */
    private suspend fun verifyDrakServer(config: ProviderConfig): DrakServerIdentity {
        require(config.id == Ids.DRAK) { "not the DRAK provider" }
        val token = keyOf(config)
        require(token.length >= MIN_DRAK_TOKEN_LENGTH) { "DRAK server token is missing or too short" }
        val raw = Http.getJson(
            "${normalizeBase(config.baseUrl)}/drak/status",
            mapOf("Authorization" to "Bearer $token"),
        )
        val status = JSONObject(raw)
        require(status.optString("model_id") == "drak-llm") { "endpoint did not identify as model_id=drak-llm" }
        require(status.optString("format") == "drak-llm-pytorch") { "endpoint is not a DRAK PyTorch checkpoint server" }
        require(status.optString("weights_origin") == "random-init") { "checkpoint was not initialized from scratch" }
        require(!status.optBoolean("pretrained_weights_used", true)) { "checkpoint reports pretrained weights" }
        require(!status.optBoolean("third_party_model_outputs_used", true)) { "checkpoint reports third-party model outputs" }
        val digest = status.optString("weights_sha256")
        require(Regex("^[0-9a-fA-F]{64}$").matches(digest)) { "server returned an invalid weights SHA-256" }
        val tokenizerDigest = status.optString("tokenizer_sha256")
        require(Regex("^[0-9a-fA-F]{64}$").matches(tokenizerDigest)) { "server returned an invalid tokenizer SHA-256" }
        return DrakServerIdentity(digest.lowercase(), tokenizerDigest.lowercase())
    }

    private fun build(i: ProviderInfo): AiProvider {
        val c = i.config
        val key = { keyOf(c) }
        val model = { store.getProvider(c.id)?.model ?: c.model }
        return when (i.kind) {
            ProviderKind.OPENAI -> OpenAiProvider(c.id, key, model, baseUrls[i.kind] ?: "https://api.openai.com")
            ProviderKind.ANTHROPIC -> AnthropicProvider(c.id, key, model, baseUrls[i.kind] ?: "https://api.anthropic.com")
            ProviderKind.GEMINI -> GeminiProvider(c.id, key, model, baseUrls[i.kind] ?: "https://generativelanguage.googleapis.com")
            ProviderKind.OPENAI_COMPATIBLE -> OpenAiProvider(c.id, key, model, normalizeBase(c.baseUrl))
        }
    }

    fun setEnabled(id: String, on: Boolean) {
        if (id == Ids.DRAK) {
            testedDrakWeightsSha256 = null
            testedDrakTokenizerSha256 = null
        }
        store.getProvider(id)?.let { store.upsertProvider(it.copy(enabled = on)) }
    }
    fun setModel(id: String, model: String) {
        if (id == Ids.DRAK) {
            testedDrakWeightsSha256 = null
            testedDrakTokenizerSha256 = null
        }
        store.getProvider(id)?.let { store.upsertProvider(it.copy(model = model.trim())) }
    }
    fun remove(id: String) { if (!isBuiltIn(id)) { store.deleteProvider(id); keys.setProviderKey(id, "") } }

    /** HTTPS only, except plain HTTP to the device itself (local model server). Returns an Arabic error or null. */
    private fun checkBase(b: String): String? {
        val uri = runCatching { URI(b) }.getOrNull() ?: return "عنوان الخادم غير صالح"
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (host.isNullOrBlank()) return "عنوان الخادم يجب أن يحتوي على اسم مضيف صالح"
        val localHttpHosts = setOf("localhost", "127.0.0.1", "10.0.2.2")
        if (scheme != "https" && !(scheme == "http" && host in localHttpHosts)) {
            return "استخدم HTTPS؛ HTTP مسموح فقط للخادم المحلي (localhost أو 127.0.0.1 أو 10.0.2.2)"
        }
        return null
    }

    fun brain(): ProviderConfig? = store.getProvider(Ids.DRAK)

    /** Sets up (or updates) the private DRAK LLM server. The token is encrypted and never shown again. */
    fun configureBrain(baseUrl: String, model: String, token: String): String? {
        if (model.isBlank()) return "اسم النموذج مطلوب"
        val b = normalizeBase(baseUrl)
        checkBase(b)?.let { return it }
        val old = brain()
        val effectiveToken = token.trim().ifBlank { keys.providerKey(Ids.DRAK) }
        if (effectiveToken.length < MIN_DRAK_TOKEN_LENGTH) {
            return "رمز خادم DRAK مطلوب ويجب ألا يقل عن 24 حرفًا/رقمًا. اتركه فارغًا فقط إذا كان هناك رمز صالح محفوظ."
        }
        testedDrakWeightsSha256 = null
        testedDrakTokenizerSha256 = null
        store.upsertProvider(ProviderConfig(Ids.DRAK, ProviderKind.OPENAI_COMPATIBLE.name, "DRAK LLM (خادم خاص)", b, model.trim(), old?.enabled ?: true, null, null, null))
        if (token.isNotBlank()) keys.setProviderKey(Ids.DRAK, token.trim())
        return null
    }
    fun clearBrain() {
        testedDrakWeightsSha256 = null
        testedDrakTokenizerSha256 = null
        store.deleteProvider(Ids.DRAK)
        keys.setProviderKey(Ids.DRAK, "")
    }

    /** @return error text, or null when added. */
    fun addCustom(name: String, baseUrl: String, model: String, key: String): String? {
        if (name.isBlank() || model.isBlank()) return "الاسم والنموذج مطلوبان"
        val b = normalizeBase(baseUrl)
        checkBase(b)?.let { return it }
        val id = "custom_" + name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { System.currentTimeMillis().toString() }
        if (store.getProvider(id) != null) return "يوجد مزود بنفس الاسم"
        store.upsertProvider(ProviderConfig(id, ProviderKind.OPENAI_COMPATIBLE.name, name.trim(), b, model.trim(), true, null, null, null))
        if (key.isNotBlank()) keys.setProviderKey(id, key)
        return null
    }

    /** Real round-trip. DRAK additionally proves the exact random-init checkpoint identity via /drak/status. */
    suspend fun test(id: String): String {
        val info = info(id) ?: return "المزود غير موجود"
        if (!info.hasKey) return "لا يوجد مفتاح/عنوان صالح"
        if (id == Ids.DRAK) {
            testedDrakWeightsSha256 = null
            testedDrakTokenizerSha256 = null
        }
        return try {
            val out = withTimeout(25_000) {
                meter(info, build(info)).reply("Answer with the single word OK.", listOf(ChatTurn("user", "ping")))
            }
            if (id == Ids.DRAK) {
                val identity = withTimeout(10_000) { verifyDrakServer(info.config) }
                testedDrakWeightsSha256 = identity.weightsSha256
                testedDrakTokenizerSha256 = identity.tokenizerSha256
            }
            store.updateProviderStatus(id, "OK", null, System.currentTimeMillis())
            events?.log("INFO", "provider:$id", "connection and identity test OK")
            if (id == Ids.DRAK) "تم التحقق من بصمتي أوزان DRAK وtokenizer ✓ (${testedDrakWeightsSha256?.take(12)}… / ${testedDrakTokenizerSha256?.take(12)}…)"
            else "متصل ✓ (الرد: ${out.take(40)})"
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) fail(id, "انتهت المهلة")
            else throw e
            if (id == Ids.DRAK) {
                testedDrakWeightsSha256 = null
                testedDrakTokenizerSha256 = null
            }
            "فشل الاتصال: انتهت المهلة"
        } catch (e: Exception) {
            if (id == Ids.DRAK) testedDrakWeightsSha256 = null
            fail(id, e.message ?: e.toString())
        }
    }

    /** Step-by-step check of the private brain with a real Arabic question; never claims "thinking works" from a connection alone. */
    suspend fun diagnoseBrain(): com.drak.ai.brain.BrainDiagnosis {
        val cfg = brain() ?: return com.drak.ai.brain.BrainDiagnosis(com.drak.ai.brain.BrainProblem.NOT_CONFIGURED, "لم يُضبط خادم DRAK LLM (عنوان واسم نموذج).")
        val info = info(Ids.DRAK) ?: return com.drak.ai.brain.BrainDiagnosis(com.drak.ai.brain.BrainProblem.NOT_CONFIGURED, "المزود غير موجود")
        if (!cfg.enabled) return com.drak.ai.brain.BrainDiagnosis(com.drak.ai.brain.BrainProblem.NOT_CONFIGURED, "مزود DRAK معطّل في الإعدادات.")
        testedDrakWeightsSha256 = null
        testedDrakTokenizerSha256 = null
        val identity = try {
            withTimeout(10_000) { verifyDrakServer(cfg) }
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) return com.drak.ai.brain.BrainDiagnoser.fromError("timeout", "التحقق من هوية أوزان DRAK")
            else throw e
        } catch (e: Exception) {
            return com.drak.ai.brain.BrainDiagnoser.fromError(e.message, "التحقق من هوية أوزان DRAK")
        }
        testedDrakWeightsSha256 = identity.weightsSha256
        testedDrakTokenizerSha256 = identity.tokenizerSha256
        val listed = try { withTimeout(15_000) { listModels(Ids.DRAK) } }
            catch (e: CancellationException) { if (e is kotlinx.coroutines.TimeoutCancellationException) return com.drak.ai.brain.BrainDiagnoser.fromError("timeout", "قراءة قائمة النماذج") else throw e }
            catch (e: Exception) {
                val d = com.drak.ai.brain.BrainDiagnoser.fromError(e.message, "قراءة قائمة النماذج")
                // Many servers do not implement /v1/models: only a transport/auth failure is final here.
                if (d.problem != com.drak.ai.brain.BrainProblem.INFERENCE_FAILED) return d else emptyList()
            }
        com.drak.ai.brain.BrainDiagnoser.modelProblem(listed, cfg.model)?.let { return it }
        return try {
            val out = withTimeout(60_000) { meter(info, build(info)).reply("أنت مساعد عربي مختصر.", listOf(ChatTurn("user", com.drak.ai.brain.BrainDiagnoser.QUESTION))) }
            val d = com.drak.ai.brain.BrainDiagnoser.fromAnswer(out)
            store.updateProviderStatus(Ids.DRAK, if (d.problem == com.drak.ai.brain.BrainProblem.ANSWERED) "OK" else "FAILED", if (d.problem == com.drak.ai.brain.BrainProblem.ANSWERED) null else d.text, System.currentTimeMillis())
            d
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) com.drak.ai.brain.BrainDiagnoser.fromError("timeout", "توليد الإجابة") else throw e
        } catch (e: Exception) { com.drak.ai.brain.BrainDiagnoser.fromError(e.message, "توليد الإجابة") }
    }

    private fun fail(id: String, msg: String): String {
        if (id == Ids.DRAK) {
            testedDrakWeightsSha256 = null
            testedDrakTokenizerSha256 = null
        }
        store.updateProviderStatus(id, "FAILED", msg, null)
        events?.log("WARN", "provider:$id", "connection test failed: $msg")
        return "فشل الاتصال: ${msg.take(160)}"
    }

    /** Asks the vendor for its model ids so the user can pick without typing. */
    suspend fun listModels(id: String): List<String> {
        val info = info(id) ?: return emptyList()
        val c = info.config
        val raw = when (info.kind) {
            ProviderKind.OPENAI -> Http.getJson("${baseUrls[info.kind] ?: "https://api.openai.com"}/v1/models", mapOf("Authorization" to "Bearer ${keyOf(c)}"))
            ProviderKind.ANTHROPIC -> Http.getJson("${baseUrls[info.kind] ?: "https://api.anthropic.com"}/v1/models", mapOf("x-api-key" to keyOf(c), "anthropic-version" to "2023-06-01"))
            ProviderKind.GEMINI -> Http.getJson("${baseUrls[info.kind] ?: "https://generativelanguage.googleapis.com"}/v1beta/models?pageSize=200", mapOf("x-goog-api-key" to keyOf(c)))
            ProviderKind.OPENAI_COMPATIBLE -> Http.getJson("${normalizeBase(c.baseUrl)}/v1/models", keyOf(c).let { if (it.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $it") })
        }
        return parseModelIds(info.kind, raw)
    }

    fun parseModelIds(kind: ProviderKind, raw: String): List<String> {
        val o = JSONObject(raw)
        return if (kind == ProviderKind.GEMINI) {
            val a = o.optJSONArray("models") ?: return emptyList()
            (0 until a.length()).map { a.getJSONObject(it) }
                .filter { m -> m.optJSONArray("supportedGenerationMethods")?.let { g -> (0 until g.length()).any { g.getString(it) == "generateContent" } } ?: true }
                .map { it.getString("name").removePrefix("models/") }
        } else {
            val a = o.optJSONArray("data") ?: return emptyList()
            (0 until a.length()).map { a.getJSONObject(it).getString("id") }
        }.sorted()
    }
}
