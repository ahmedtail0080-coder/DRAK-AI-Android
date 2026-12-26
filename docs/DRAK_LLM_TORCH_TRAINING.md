# DRAK LLM — real from-scratch PyTorch training path

## Current status — code path, not a trained model
The repository contains two distinct engines:
- The original NumPy engine is a small correctness/reference implementation used by CI fixtures.
- \`drakllm.torch_engine\` is an optional PyTorch backend for training larger decoder-only Transformers on an owner-controlled GPU host.

The PyTorch backend initializes every parameter locally from a seeded random initializer. It does not download or load pretrained model weights and does not call ChatGPT, Claude, Gemini, or other model APIs.

**No licensed corpus or owner-controlled GPU host has been supplied in this repository, and no real DRAK language-model training run has happened.** The only existing trained output is the explicitly non-assistant synthetic fixture. A model card produced by the new trainer remains \`usable_as_assistant=false\` and capability suites remain \`NOT_RUN\` until separately evaluated.

## Host requirements
- A Linux or Windows machine with a supported Python version and a GPU that has enough VRAM for the chosen model, context length, batch size and optimizer state.
- Install the PyTorch build matching that machine's CPU/CUDA/ROCm runtime. Do not copy a random wheel or assume the Android phone can train it.
- The OPPO A3s is the app client only. It must not run this training job.

Install base and optional training dependencies:

\`\`\`bash
python -m venv .venv
source .venv/bin/activate
python -m pip install --upgrade pip
python -m pip install -r llm/requirements-torch.txt
\`\`\`

For CUDA, choose the exact PyTorch wheel from the official PyTorch install selector for the host driver/runtime. The requirements file intentionally does not guess a CUDA wheel.

## Source manifest

Create a private JSON manifest on the owner-controlled training host. Do not commit private corpus files or user conversations.

Example structure (replace the examples with real files and verified rights):

\`\`\`json
{
  "sources": [
    {
      "id": "licensed-arabic-corpus-v1",
      "path": "./corpus/arabic.txt",
      "license": "CC-BY-4.0",
      "license_verified": true,
      "license_evidence": "URL or local record proving the owner reviewed the exact licence and training rights",
      "rights_training": true,
      "origin": "human",
      "kind": "licensed_public_text"
    },
    {
      "id": "owner-written-egyptian-v1",
      "path": "./corpus/owner-written-egyptian.txt",
      "license": "owner-owned-with-training-permission",
      "rights_training": true,
      "origin": "human",
      "kind": "owner_written"
    }
  ]
}
\`\`\`

Each source file is UTF-8 text, one document per line. A source is rejected unless `license_verified=true` and `license_evidence` contains a non-empty reference to the exact licence/rights review, in addition to `rights_training=true`. This is an owner attestation plus an audit reference, not an automatic legal verification service. The owner must actually read the legal terms and retain proof of training rights. Do not label a source CC0/CC-BY or owner-owned unless it truly has those rights.

For conversational assistant training, a source may use `kind: "chat_jsonl"`. Each UTF-8 line is a JSON object with a `messages` array, for example:

```json
{"messages":[{"role":"system","content":"أنت دحروجة."},{"role":"user","content":"ازيك؟"},{"role":"assistant","content":"أنا بخير، أقدر أساعدك إزاي؟"}]}
```

The reader accepts an optional first `system` message, then alternating `user` and `assistant` messages, and requires the final message to be an assistant response. Tool/function roles, malformed records, empty messages and oversized conversations are rejected. The project BPE tokenizer maps `<|system|>`, `<|user|>` and `<|assistant|>` to dedicated reserved token IDs; these are not ordinary byte fragments. Each document receives its own EOS marker and generation stops on EOS or an unexpected new user/system marker.

Plain-text corpora alone train general text continuation; they do not teach DRAK the assistant turn structure. To train an assistant, include enough lawfully usable, reviewed conversations with high-quality assistant responses. For private chat exports, keep `kind: "user_chat"`; the data gate refuses them unless the exact source ID is explicitly approved, and approval still requires the owner to have the rights and privacy basis to use that data.

The existing data gate rejects unknown/unlicensed sources, sources without explicit training rights, model-generated data by default, and private user chats/device files by default. Explicit source-ID approval is available for exceptional private sources, but it is not a recommendation to train on private content. Never approve a source if the owner lacks the right to use it.

The data pipeline normalizes Arabic Unicode, removes tatweel, deduplicates documents, redacts common secret/PII patterns, and deterministically splits documents into train/validation/test. This is a baseline safety pipeline, not a complete legal or privacy review.

## Run a GPU training job

Start conservatively with a small architecture and verify memory use first:

\`\`\`bash
python -m drakllm.cli train-torch \
  --manifest ./training-manifest.json \
  --out ./runs/drak-llm-small-001 \
  --vocab-size 8192 \
  --d-model 512 \
  --layers 8 \
  --heads 8 \
  --d-ff 2048 \
  --context 1024 \
  --steps 10000 \
  --batch-size 4 \
  --learning-rate 0.0003 \
  --device cuda
\`\`\`

Adjust model dimensions, context, batch size and steps to the actual GPU and corpus. A successful job produces:
- \`tokenizer.json\` — project-trained byte-BPE vocabulary and merges.
- \`train_tokens.bin\`, \`val_tokens.bin\`, \`test_tokens.bin\` — tokenized splits.
- \`training.jsonl\` — step and validation logs.
- \`checkpoint-step-*.pt\` — periodic checkpoints.
- \`drak-llm-from-scratch.pt\` — best validation checkpoint.
- \`model-card.json\` — architecture, provenance, data report, loss/perplexity, file hashes and acceptance status.

The model card will not claim that the model is an assistant. Training loss and perplexity alone do not prove instruction following, Arabic quality, reasoning, programming, or safety.

## Private inference server

Use a strong host. Set the bearer token in the host's environment; never put it in the repo or in a chat message:

\`\`\`bash
export DRAK_LLM_API_TOKEN="$(python -c 'import secrets; print(secrets.token_hex(32))')"
python -m drakllm.torch_serve \
  --checkpoint ./runs/drak-llm-small-001/drak-llm-from-scratch.pt \
  --tokenizer ./runs/drak-llm-small-001/tokenizer.json \
  --host 127.0.0.1 \
  --port 8000 \
  --device cuda
\`\`\`

The server implements:
- \`GET /v1/models\`
- \`POST /v1/chat/completions\`
- bearer-token authorization
- bounded JSON request sizes and output token counts
- no request-body logging
- no external model fallback

Loopback HTTP is for local testing only. For a phone connecting over a network, use a real TLS reverse proxy or a private VPN with HTTPS. Only set \`DRAK_LLM_TLS_TERMINATED=1\` when traffic is actually protected by an owner-managed TLS proxy, then bind the inference server to the proxy's private interface. Never expose the plain HTTP port directly to the public Internet.

Configure the app's Models → DRAK LLM endpoint with the HTTPS URL, model ID \`drak-llm\`, and the token. Run the app's connection test. The app should report the private server status; no DRAK model can answer before a real checkpoint is trained and loaded.

## Evaluation and activation gate
The current trainer deliberately leaves these capability suites as \`NOT_RUN\`:
- \`arabic_chat\`
- \`egyptian_dialect\`
- \`reasoning\`
- \`summarize\`
- \`code\`
- \`refusal_safety\`

Before a model can be activated in DRAK AI, create licensed, held-out evaluation sets, run each suite against the exact checkpoint hash, record evaluator/method/version, and pass the app's \`EvalGate\`. Use independent human review for response quality and safety; do not equate token accuracy or low perplexity with ChatGPT/Claude-level capability. Keep the prior accepted checkpoint for rollback.

## Honest limitations
- This is an initial GPU training backend, not evidence of an achieved ChatGPT/Claude-equivalent model.
- The tokenizer training and current data preparation are memory-intensive; billion-token scale requires a more streaming/distributed data pipeline and substantial compute.
- The trainer currently uses ordinary AdamW and full-precision PyTorch tensors; mixed precision, distributed data parallel, optimizer-state resume, KV cache, quantized inference and multi-GPU scaling remain future engineering work.
- No paid GPU/hosting can be started without Ahmed's explicit approval.
- No private phone data is uploaded or used for training automatically.
