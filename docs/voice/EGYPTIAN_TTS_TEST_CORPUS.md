# Egyptian TTS regression corpus

**Purpose:** Stable, hand-written evaluation text for Egyptian/Cairene TTS integration.  
**Status:** A pinned Python phoneme/token/stress baseline has been generated for all 30 cases in shape-rules-only mode. No audio has been generated or scored yet.  
**Use:** Run every line through the full text → Egyptian frontend → acoustic model → waveform path for both `arzcs_male` and `arzcs_female` when the complete model is available. This corpus is for evaluation, not model fine-tuning.

## Test sentences

| ID | Coverage | Text to synthesize |
|---|---|---|
| EG01 | Greeting / Egyptian colloquial | أهلا بيك، عامل إيه النهارده؟ |
| EG02 | Casual question | إزيك؟ الدنيا معاك ماشية إزاي؟ |
| EG03 | Conversational response | أنا موجود، قولّي محتاج إيه. |
| EG04 | Egyptian negation | ماتقلقش، هراجع الموضوع وأقولك اللي وصلت له. |
| EG05 | Negation / consent | مش هغيّر أي حاجة غير لما توافق. |
| EG06 | Natural rhythm | خلينا نمشي خطوة خطوة من غير استعجال. |
| EG07 | Imperative | افتح المحادثة اللي كنا بنتكلم فيها امبارح. |
| EG08 | Future / colloquial | هبعتلك ملخص واضح بعد ما أخلص المراجعة. |
| EG09 | Question / storage terms | هو الملف ده اتحفظ على الكارت ولا على ذاكرة الموبايل؟ |
| EG10 | Spoken time | عندي ميعاد الساعة تلاتة ونص. |
| EG11 | Number: 100 | المبلغ مية جنيه، مش ألف. |
| EG12 | Homograph: water | أنا عايز مية ساقعة، مش عصير. |
| EG13 | Planning | قولّي مواعيد الاجتماع بكرة. |
| EG14 | Arabic-English with article | لو سمحت، افتح الـ meeting وسجّل الملخص. |
| EG15 | English app name | ابعتلي الـ link على الـ WhatsApp. |
| EG16 | Technical code-switching | الـ update الجديد محتاج يتراجع قبل التثبيت. |
| EG17 | Technical acronym / product | هنرفع الـ APK على GitHub بعد ما الاختبارات تخلص. |
| EG18 | English noun after article | شغّل الـ camera، بس استأذن مني قبل التصوير. |
| EG19 | Technical code-switching | الـ AI model محتاج وقت عشان يحمل أول مرة. |
| EG20 | Privacy / consent | أنا مش موافق على إرسال أي بيانات للخارج. |
| EG21 | Assistant name | دحروجة، اسمعيني كويس. |
| EG22 | Assistant call | يا دحروجة، ردي عليا بصوت واضح. |
| EG23 | Repeat request | ممكن تعيدي آخر جملة تاني؟ |
| EG24 | Stop command | وقف الصوت دلوقتي. |
| EG25 | Offline behavior message | لو النت فصل، كملي الكلام من غير إنترنت. |
| EG26 | Dialect / colloquial phrase | الجو حر شوية النهارده، بس بالليل هيبقى ألطف. |
| EG27 | Arabic-Indic numerals | بكرة الساعة ١٠ الصبح هنراجع الإصدار الجديد. |
| EG28 | Link / explanation request | هل تقدر تفتح الرابط ده وتشرحلي محتواه؟ |
| EG29 | Homograph contrast | خدي بالك من الفرق بين مية بمعنى ماء ومية بمعنى مئة. |
| EG30 | Long mixed sentence | بعد ما تخلصي مراجعة الـ APK، افتحي GitHub واتأكدي إن آخر نسخة اترفعت من غير أخطاء. |

## How Claude should run the regression

1. Keep the exact text above unchanged as the canonical input set. If a correction is needed, add a new test ID and record why; do not silently rewrite an old case.
2. Generate both voices at normal speed first. Save WAV files outside the APK build output and record the model revision, frontend revision, runtime version, device/CPU, thread count and SHA-256 of every model asset.
3. Listen to all 30 outputs. Record per-sentence: intelligibility, Egyptian-dialect naturalness, missing/added words, stress/prosody, pause quality and English-word handling. Mark a line as failed rather than guessing what was intended.
4. Compare the male/female voices separately. Do not infer quality of one voice from the other.
5. Repeat with airplane mode enabled after the model has been installed. Verify that the local generation path does not open a network connection.
6. Run the same set on the target OPPO A3s (Android 8.1 / API 27) and record cold-load time, warm-load time, generation duration, peak memory and any thermal slowdown.

## Important interpretation notes

- The two `مية` cases intentionally test the same unvowelled form in different contexts. Keep both: this model family documents that some ambiguous undiacritized forms are not always resolved correctly.
- The article form `الـ` before English words is intentional. Do not remove the tatweel from these test inputs; the model card documents it as part of its code-switching convention.
- A successful ONNX vocoder-only test does not pass this corpus. Every case must be synthesized from raw text through the complete frontend and acoustic predictor.
- This is evaluation text, not evidence that the model has already passed. Record actual listening and device results only after running them.
