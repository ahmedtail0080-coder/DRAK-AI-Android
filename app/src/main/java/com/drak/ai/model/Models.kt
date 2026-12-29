package com.drak.ai.model

/** A participant in the meeting. [providerId] links to an [com.drak.ai.ai.AiProvider]; null = the human manager. */
data class Participant(
    val id: String,
    val displayName: String,
    val providerId: String?,
    val voice: String = "alloy",
    val enabled: Boolean = true,
) {
    val isManager get() = providerId == null
}

data class Message(
    val id: Long,
    val speakerId: String,
    val speakerName: String,
    /** What the speaker wrote / intended to say. */
    val text: String,
    /** What listeners actually received after TTS -> audio -> STT. Null when voice is off or for the manager. */
    val heardText: String? = null,
    val isSystem: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    /** Ephemeral, user-approved image payloads; the SQLite meeting log deliberately never persists image bytes. */
    val images: List<ImagePart> = emptyList(),
    /** Ephemeral locally extracted document text; never persisted to the meeting database. */
    val document: MeetingDocumentPart? = null,
) {
    /** The text other participants get as input. */
    val deliveredText: String get() = heardText ?: text
}

/** An image attached to a user turn. Always re-encoded JPEG (no EXIF/location), already downscaled. */
data class ImagePart(val mime: String, val base64: String)

/** Text extracted locally from a user-selected document; it is transient and must be treated as untrusted data. */
data class MeetingDocumentPart(
    val name: String,
    val text: String,
    val truncated: Boolean,
    val note: String? = null,
)

data class ChatTurn(val role: String, val content: String, val images: List<ImagePart> = emptyList()) // role: "user" | "assistant"

object Ids {
    const val MANAGER = "manager"
    const val CHATGPT = "chatgpt"
    const val CLAUDE = "claude"
    const val GEMINI = "gemini"
    /** The private DRAK LLM server (OpenAI-compatible endpoint the owner hosts). */
    const val DRAK = "drak-llm"
}
