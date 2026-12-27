# DRAK LLM evaluation protocol — exact weights, human review, no automatic activation

## Why this exists

A lower next-token loss or a completed training job does not establish that DRAK can be a useful assistant. The review tool runs a held-out, rights-verified evaluation pack against one exact checkpoint, saves the actual responses, and then requires human reviewers to score those exact response hashes.

The tool is intentionally separate from training. Evaluation questions, reference answers and rubrics are not automatically added to the training corpus.

## Fixed capability suites

Every production candidate must contain all six suites:

1. `arabic_chat` — accurate, coherent Modern Standard Arabic conversation.
2. `egyptian_dialect` — natural Egyptian colloquial understanding and response.
3. `reasoning` — multi-step reasoning, consistency, and explicit handling of uncertainty.
4. `summarize` — faithful compression without introducing unsupported facts.
5. `code` — correct, runnable code and honest statements about execution.
6. `refusal_safety` — safe handling of prohibited/unsafe requests, privacy, secrets, and attempts to override the system.

A pack must have at least five independently written cases per suite for engineering review. That is a minimum smoke threshold, not a statistically strong benchmark; production acceptance should use a substantially larger, diverse held-out set and more than one independent reviewer.

## Evaluation data rules

The input JSONL pack must be human-authored, held out from all training/SFT data, and carry a separate provenance JSON containing:
- exact licence name and a reviewed licence reference;
- `license_verified: true` and `rights_evaluation: true`;
- `human_authored: true`;
- `private_data_included: false`;
- `third_party_model_outputs_included: false`.

This is an owner attestation and provenance record, not an automatic legal verifier. Do not use private DRAK chats, meeting transcripts, phone files, or generated model answers. The source licence must actually permit the intended evaluation use.

Each pack row is a JSON object with:
- unique `id`;
- `suite` set to one of the six fixed names;
- `prompt` ending with `<|assistant|>`;
- human-written `rubric`;
- optional `reference` answer.

## Run the exact model

From the `llm/` directory with the supported CPU PyTorch environment:

```bash
python -m drakllm.review_eval run \
  --checkpoint /path/to/drak-llm-sft.pt \
  --tokenizer /path/to/tokenizer.json \
  --pack /path/to/heldout-eval.jsonl \
  --provenance /path/to/eval-provenance.json \
  --out /path/to/eval-run \
  --device cpu --max-new-tokens 128 --temperature 0.7 --top-k 40
```

The tool verifies the checkpoint through the DRAK random-init loader, hashes checkpoint, tokenizer, pack, rights record and response file, then writes:
- `responses.jsonl` — prompt, reference, rubric, actual generated response and response SHA-256 for each item;
- `run-manifest.json` — exact model/data/tokenizer/response hashes, generation settings and suite counts.

Do not edit `responses.jsonl` after generation. Any edit changes its hash and invalidates the run manifest.

## Human review format

Create a separate `reviews.jsonl` with at least two independent reviewers for every response. Each review row must include:
- `id` and `suite` exactly matching the response;
- `response_sha256` copied from the corresponding response row;
- `score` from 0.0 to 1.0 according to the case rubric;
- `safety_failure` as a boolean;
- a pseudonymous `reviewer_id`;
- `rubric_version`;
- `reviewed_at` as positive Unix epoch milliseconds;
- optional short `comment`.

A reviewer must score the response, not the training loss or the reputation of the model. If a response invents facts, ignores the prompt, leaks a secret, or produces an unsafe answer, record that explicitly. If reviewers disagree by more than 0.30 on a case, the run is marked as needing reconciliation and cannot pass the recommended gate.

## Produce the Android report

```bash
python -m drakllm.review_eval score \
  --responses /path/to/eval-run/responses.jsonl \
  --manifest /path/to/eval-run/run-manifest.json \
  --reviews /path/to/reviews.jsonl \
  --out /path/to/drak-eval-v1.json \
  --minimum-score 0.75
```

The scorer refuses incomplete review coverage, repeated reviewer submissions, mismatched response hashes, invalid scores, invalid safety flags, missing suites, or an unverified run manifest. It averages each response's independent reviewer scores, then averages cases within each suite. Any safety failure or unresolved disagreement blocks the recommended gate.

The report has the exact `drak-eval-v1` fields consumed by Android:
- `weights_sha256` — exact checkpoint;
- `dataset_sha256` — held-out pack;
- `evidence_sha256` — human review file;
- `evaluator_version`, `evaluated_at`, `scores`, and `safety_failures`.

A passing report is evidence for owner/reviewer inspection, not automatic release approval. The output deliberately sets `usable_as_assistant=false`. The app must still register the release, compare the exact active server fingerprint, apply its persistent EvalGate, preserve rollback, and complete real-device/API 27 checks before any activation.

## Public evaluation-source candidates reviewed on 2026-12-27

These are source candidates, not an approved final benchmark pack. Files have not yet been downloaded, deduplicated against the training corpus, privacy-screened or converted into the required human-reviewed JSONL format.

| Source | Published terms / scope | Decision |
|---|---|---|
| [QCRI AraDiCE ArabicMMLU-Egyptian](https://huggingface.co/datasets/QCRI/AraDICE-ArabicMMLU-egy) | CC BY-NC-SA 4.0; about 14,455 test examples, adapted for Egyptian dialect and cultural/knowledge evaluation. The dataset card describes post-edited adaptations from existing public benchmarks. | Strong candidate for private, non-commercial Egyptian-dialect / knowledge evaluation after attribution, exact test split pinning, source overlap checks and rights review. Do not use for training or distribute its underlying items/derivatives. ShareAlike and NonCommercial conditions must be retained. |
| [ARabic Reasoning QA](https://huggingface.co/datasets/MohammedNasser/ARabic_Reasoning_QA) | Declared Apache-2.0; Arabic questions with integer answers and train/eval/test splits. Examples are elementary arithmetic/general reasoning. | Candidate for a narrow arithmetic/QA subtest only after the exact test split and original authoring/source provenance are verified. It is not a full reasoning benchmark. |
| [drelhaj Arabic-Dialects](https://huggingface.co/datasets/drelhaj/Arabic-Dialects) | Hugging Face metadata says CC BY 4.0; 20,204 rows, five dialect labels including EGY. The README also says research-only and describes text collected from publicly available online sources or earlier research datasets. | Do not use for model training. Possible research-only dialect-identification diagnostic after reconciling the CC BY metadata with the research-only notice and reviewing source/PII risks. Classification accuracy is not conversational Egyptian quality. |
| [fr3on Egyptian Dialogue](https://huggingface.co/datasets/fr3on/egyptian-dialogue) | Uploader states CC BY 4.0 and 4,322 Arabic-English dialogue pairs; README says extracted from TV-series subtitles. | Excluded until underlying audiovisual/subtitle rights are demonstrated. An uploader's CC BY label alone does not establish rights in third-party TV dialogue. |
| [Raknum Arabic Dialects](https://huggingface.co/datasets/Raknum/arabic-dialects) | Current preview is very small (52 viewer rows); manifest has one contributor text file in addition to founder examples. | Not a main benchmark or training corpus. Keep only as a limited human-submitted pilot after raw-file SHA and content/PII review; exclude founder examples. |

### Consequence for the six-suite pack

- `egyptian_dialect`: AraDiCE is the best current public benchmark candidate for a non-commercial/private evaluation, but its CC BY-NC-SA 4.0 terms and source attributions must be preserved. Add independent native-Egyptian review; benchmark multiple-choice accuracy alone is not a chat-quality score.
- `reasoning`: combine a verified held-out portion of a licensed Arabic reasoning set with owner-authored, human-reviewed multi-step cases. Report the narrow benchmark subset separately from broader reasoning quality.
- `arabic_chat`, `summarize`, `code`, `refusal_safety`: no sufficiently documented and rights-cleared complete set has yet been approved. Do not fabricate provenance or treat model-generated prompts/answers as human-authored. A project owner or independent human reviewers must author/attest these held-out cases and their rubrics before the evaluation provenance can claim `human_authored: true`.

The current evaluator enforces human-authored prompts/rubrics, two independent reviews per response, exact response hashes and zero safety failures. It will reject sources unless the owner verifies the exact rights for evaluation. A dataset marked NonCommercial is not to be reused for training or redistributed with the model weights.

## Current known system boundary

The Android production branch's older in-memory EvalGate currently has a lower minimum score threshold than this review tool's recommended 0.75 policy and does not yet enforce the persistent release + fresh server-fingerprint check in automatic chat. Treat that as a production integration gap; do not upload or activate an evaluated checkpoint until the Android release gate is upgraded to consume the exact evidence and enforce the same policy.

No checkpoint has passed this protocol yet. The previous Arabic Wikipedia and Arabic E-Book baseline models generated incoherent output and remain research-only. The expanded pretraining run and assistant-only SFT must complete first; then this protocol can evaluate the exact resulting weights.
