// Differential-test harness. Runs the REAL Kotlin frontend code (unmodified files from the repo)
// one request per stdin line: OP<TAB>arg<TAB>arg... Every argument is base64url (no padding).
// Every response is one line: OK<TAB>... | UNSUP<TAB>reason | ERR<TAB>exception-class.
import com.drak.ai.voice.egyptian.EgyptianArabicG2p
import com.drak.ai.voice.egyptian.EgyptianPipelineResult
import com.drak.ai.voice.egyptian.EgyptianPhrase
import com.drak.ai.voice.egyptian.EgyptianRunKind
import com.drak.ai.voice.egyptian.EgyptianSpeechPipeline
import com.drak.ai.voice.egyptian.EgyptianTextFrontend
import com.drak.ai.voice.egyptian.EgyptianArticlePrefix
import java.util.Base64

val dec = Base64.getUrlDecoder()
val enc = Base64.getUrlEncoder().withoutPadding()

fun d(s: String): String = if (s.isEmpty()) "" else String(dec.decode(s), Charsets.UTF_8)
fun e(s: String): String = if (s.isEmpty()) "" else enc.encodeToString(s.toByteArray(Charsets.UTF_8))

fun main() {
    val reader = System.`in`.bufferedReader(Charsets.UTF_8)
    val out = System.out.bufferedWriter(Charsets.UTF_8)
    while (true) {
        val line = reader.readLine() ?: break
        val parts = line.split("\t")
        val response = try {
            handle(parts)
        } catch (ex: Throwable) {
            "ERR\t" + ex.javaClass.simpleName
        }
        out.write(response)
        out.write("\n")
        out.flush()
    }
}

fun handle(p: List<String>): String {
    return when (p[0]) {
        "NORM" -> "OK\t" + e(EgyptianTextFrontend.normalize(d(p[1])))
        "SPLIT" -> "OK\t" + EgyptianTextFrontend.splitPhrases(d(p[1])).joinToString(";") {
            e(it.text) + "^" + (it.punctuation?.let { c -> e(c.toString()) } ?: "-")
        }
        "RUNS" -> "OK\t" + EgyptianTextFrontend.runs(d(p[1])).joinToString(",") { r ->
            val kind = if (r.kind == EgyptianRunKind.ARABIC) "ar" else "en"
            val art = r.article
            val ap = art?.let { e(it.prefix) } ?: "-"
            val av = art?.let { e(it.article) } ?: "-"
            kind + "~" + e(r.text) + "~" + ap + "~" + av
        }
        "IPA" -> "OK\t" + EgyptianTextFrontend.tokenizeIpa(d(p[1])).joinToString(";") { w ->
            w.phones.joinToString(",") { ph -> e(ph.symbol) + "@" + ph.stress }
        }
        "ART" -> {
            val prefix = d(p[1]); val article = d(p[2]); val first = d(p[3]); val initial = p[4] == "1"
            val phones = EgyptianTextFrontend.englishArticlePhones(EgyptianArticlePrefix(prefix, article), first, initial)
            "OK\t" + phones.joinToString(",") { ph -> e(ph.symbol) + "@" + ph.stress + "@" + (if (ph.optional) "1" else "0") }
        }
        "PREP" -> {
            val text = d(p[1])
            // Each IPA run is "x" + base64url so that an empty IPA string keeps its slot.
            val ipas = if (p.size > 2 && p[2].isNotEmpty()) p[2].split("|").map { d(it.substring(1)) } else emptyList()
            var next = 0
            val g2p = EgyptianArabicG2p { _ -> ipas.getOrNull(next++) }
            when (val r = EgyptianSpeechPipeline.prepare(text, g2p)) {
                is EgyptianPipelineResult.Unsupported -> "UNSUP\t" + e(r.reason)
                is EgyptianPipelineResult.Ready -> {
                    val o = r.output
                    "OK\t" + o.symbols.joinToString(",") { e(it) } + "\t" +
                        o.tokenIds.joinToString(",") + "\t" + o.stressIds.joinToString(",") + "\t" +
                        o.optionalFlags.joinToString(",") { if (it) "1" else "0" } + "\t" +
                        o.unknownPhones.joinToString(",") { e(it) }
                }
            }
        }
        else -> "ERR\tUnknownOp"
    }
}
