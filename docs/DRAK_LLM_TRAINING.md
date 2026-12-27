# DRAK LLM — from-scratch training status and limits

## Decision and model identity

DRAK's own weights are trained from random initialization. Do not relabel a third-party pretrained model as DRAK-trained. The optional Qwen3-0.6B GGUF candidate is a separate external baseline only; it has not been integrated into the Android app or approved as DRAK weights.

The OPPO A3s (Android 8.1 / API 27, 2 GB RAM) is the app/control client, not a training host. Current training uses a standard GitHub-hosted CPU runner on this public repository. No paid GPU, larger paid runner, paid endpoint, or rented server is authorized.

## Verified from-scratch experiments

### Arabic Wikipedia / NumPy reference experiment

- Workflow run: [51986719695](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/51986719695).
- Random-init model: 1,004,416 parameters, vocabulary 4,000, 8,000 steps, CPU, exact resume at step 4,000.
- Final training loss 4.44046; validation loss 4.65138; validation perplexity 104.7295.
- The source was an Arabic Wikipedia dump prefix under CC BY-SA 4.0 and GFDL. The ShareAlike implications for model weights remain unresolved; do not redistribute this checkpoint as if rights were settled.
- Output samples were incoherent and the report set `usable_as_assistant=false`. This is a research result only.

### Arabic E-Book Corpus / PyTorch baseline

- Workflow run: [52017244544](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52017244544), job `160833048432`.
- Artifact: `drak-llm-arabic-ebooks-cpu`, ID `17940819835`.
- Dataset: University of Gothenburg / Språkbanken Arabic E-Book Corpus, distributed by the Swedish National Data Service; catalogue: https://researchdata.se/en/catalogue/dataset/2024-145/1; DOI: https://doi.org/10.5878/7rbh-gy93.
- Declared licence: CC BY 4.0. Preserve attribution and the full provenance record with every derivative. No private user conversations, meeting transcripts or phone files were used.
- Prepared subset: 20 MB of cleaned Arabic text from 63 text books, 30,076 unique paragraphs. Cleaned corpus SHA-256: `fc356d2c9fbbbfb1b110f396898781fb9fae52e8686d2c207ef08a30df72fc87`.
- Random-init architecture: 1,680,800 parameters; vocabulary 4,096; width 160; 4 layers; 5 heads; context 128; batch 4.
- Training: 8,000 steps, split 4,000 + exact resume. Train-token stream: 3,671,229 tokens.
- Validation loss 5.60049; validation perplexity 270.56. Test loss 5.61398; test perplexity 274.23.
- Output samples were incoherent Latin fragments rather than meaningful Arabic. The model card explicitly set `usable_as_assistant=false`; all six capability suites were `NOT_RUN`.
- This is a completed training pipeline run, not a successful Arabic assistant.

### AEConvs Arabic dialogue preparation

- Workflow run: [52021168504](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52021168504), job `160845644290`.
- Artifact: `drak-aeconvs-arabic-human-dialogue`, ID `17940367380`.
- Source repository revision: `afnankhth/AEConvs@5834c68`; source SHA-256: `72e60c13a4ddc0cadf982ee6e7f0beabed5e1c845a32b4d64afd49f3307cd7d2`.
- Declared licence: CC BY 4.0; catalogue and citation are in the artifact `PROVENANCE.json`.
- 19,738 input rows; 4,065 complete selected conversations; 19,424 selected turns; 53 rejected rows; 55 rejected/duplicate/incomplete conversations.
- Prepared JSONL SHA-256: `67f2d6fbf0b9b4b9a54847ade8258f10737e4e38c3308b059ae6ee08b6cecb58`.
- This is human-to-human empathetic dialogue in Modern Standard Arabic. Speaker→user and Listener→assistant is only a role mapping for a continuation experiment; listener turns are not claimed to have been AI-generated. It is not Egyptian dialect, tool-use instruction data, or a complete general-assistant dataset.

## Current expanded pretraining run

The active workflow is [52080825944](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825944), on isolated branch `work/chatgpt/arabic-pretrain-extended-60k`.

- The prepared corpus uses deterministic SHA-256 pseudo-random selection across the source text members, a 20 MB cap, and a filter retaining paragraphs with at least 60% Arabic letters. The selection seed and full hashes are recorded in `PROVENANCE.json`.
- Architecture: random initialization; 7,344,384 parameters; vocabulary 8,192; width 256; 8 layers; 8 heads; feed-forward width 768; context 256.
- Schedule: 30,000 CPU steps, batch 4, learning rate 0.0003, warmup 500; stage one stops at 15,000 and stage two resumes the exact model, AdamW and RNG states to 30,000.
- Estimated sampled token positions: 30,720,000 (30,000 × 4 × 256), before any padding/selection effects. This is an exposure estimate, not a claim that 30.72M distinct tokens were consumed.
- The run must complete its final model-card/hash verification and upload before its training result can be stated. At the last verified check, it was in stage one; no final loss, perplexity or generation result exists yet.
- PyTorch CPU suite on the run's triggering head: [52080825886](https://github.com/ahmedtail0080-coder/DRAK-AI-Android/actions/runs/52080825886), successful. The full PyTorch unit suite passed.
- Android build on this experimental branch is independent of the model run and does not prove model training or device runtime.

## Assistant-only supervised dialogue fine-tuning

The SFT engine and mask implementation are separate from next-token pretraining:

- User and system content and all role markers are context only.
- Only assistant response body, its newline and EOS are loss targets.
- Validation/test loss is calculated on assistant target tokens only.
- SFT requires a random-init DRAK PyTorch checkpoint and exact matching tokenizer/model-card hashes. It rejects pretrained checkpoints and third-party model outputs.
- Exact resume binds base weights, tokenizer, source JSONL, generated token/mask streams, configuration, schedule, optimizer state and RNG state.
- CPU engineering tests passed, including mask alignment, uninterrupted-vs-split resume equivalence, and changed-setting refusal.
- No production SFT run has completed yet. The SFT workflow is prepared to consume the completed extended-pretraining artifact and AEConvs artifact; do not dispatch it against the old 8,000-step baseline.

## Egyptian dialect coverage (small pilot only)

A newly reviewed source candidate is Raknum Arabic Dialects:
- Dataset page: https://huggingface.co/datasets/Raknum/arabic-dialects
- Pinned repository revision currently inspected: `12eb827`.
- The dataset card declares CC BY 4.0 and identifies the texts as human-written Egyptian colloquial material. It has only 52 viewer rows at the inspected revision.
- The manifest lists two founder sample files and one accepted contributor file. The samples are explicitly described as guidance, not material to copy or imitate. Only the contributor file under `data/egyptian/` is a potential data candidate; its manifest row records CC BY 4.0, author attribution, the declaration reference and a SHA-256.
- The contributor declaration states that the text was written by the contributor without AI rewriting, is not copied, contains no real personal data, and allows language-model training including commercial use.

Decision: **do not add this corpus to pretraining or SFT yet**. It is one small contributor submission and cannot represent Egyptian Arabic broadly. Keep it as a possible initial human-reviewed dialect evaluation sample after verifying the exact raw file hash, scanning the content for accidental personal data, and recording attribution. Do not include the founder sample files. More contributors and independent Egyptian reviewers are needed before it can support a meaningful dialect capability score.

## Evaluation and release rules

The six fixed capability suites are:
`arabic_chat`, `egyptian_dialect`, `reasoning`, `summarize`, `code`, `refusal_safety`.

Training loss and perplexity are not capability scores. A candidate remains `usable_as_assistant=false` and must not be activated until all six suites have been evaluated on the exact checkpoint hash with held-out licensed data, independent human review, and zero safety failures. Keep base pretraining, dialogue SFT, evaluation evidence and any final weights as separate versioned artifacts with their own hashes and provenance.

## Explicit exclusions

- No private DRAK chat, meeting transcript, phone file or user memory is trained automatically.
- No ChatGPT/Claude/Gemini outputs are used to train DRAK weights.
- No paid GPU, paid hosted model API, or rented server is used without explicit owner approval.
- No candidate checkpoint is connected to Android production chat until it passes evaluation, server fingerprint verification, API 27 compatibility and actual OPPO A3s testing.
