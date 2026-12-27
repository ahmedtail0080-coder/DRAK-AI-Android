"""Optional PyTorch backend for real DRAK LLM training from random initialization.

This module never downloads or loads pretrained weights. A caller must provide a
manifest containing datasets whose licences explicitly permit training.
"""
from __future__ import annotations

import hashlib
import json
import math
import os
import random
import time
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Iterable

import numpy as np

from . import data as data_policy
from .tokenizer import BPE


@dataclass
class TorchConfig:
    vocab_size: int
    d_model: int = 512
    n_layers: int = 8
    n_heads: int = 8
    d_ff: int = 2048
    context: int = 1024
    dropout: float = 0.0

    def validate(self) -> None:
        if self.vocab_size < 262:
            raise ValueError("vocab_size must be >= 262")
        if self.d_model <= 0 or self.n_layers <= 0 or self.n_heads <= 0 or self.d_ff <= 0:
            raise ValueError("model dimensions must be positive")
        if self.d_model % self.n_heads:
            raise ValueError("d_model must be divisible by n_heads")
        if (self.d_model // self.n_heads) % 2:
            raise ValueError("rotary attention head dimension must be even")
        if self.context < 8:
            raise ValueError("context must be >= 8")
        if not 0.0 <= self.dropout < 1.0:
            raise ValueError("dropout must be in [0, 1)")


def _require_torch():
    try:
        import torch
        from torch import nn
        from torch.nn import functional as F
    except ImportError as exc:
        raise RuntimeError(
            "PyTorch is not installed. Install the PyTorch build matching the host CPU/CUDA runtime; "
            "the OPPO A3s is not a training host."
        ) from exc
    return torch, nn, F


def build_model(cfg: TorchConfig, seed: int = 0):
    """Build a new decoder-only Transformer. Every parameter is initialized locally from a PRNG."""
    torch, nn, F = _require_torch()
    cfg.validate()
    torch.manual_seed(seed)

    class RMSNorm(nn.Module):
        def __init__(self, dim: int):
            super().__init__()
            self.weight = nn.Parameter(torch.ones(dim))
            self.eps = 1e-5

        def forward(self, x):
            xf = x.float()
            norm = torch.rsqrt(xf.pow(2).mean(dim=-1, keepdim=True) + self.eps)
            return (xf * norm).to(dtype=x.dtype) * self.weight

    class CausalSelfAttention(nn.Module):
        def __init__(self):
            super().__init__()
            self.heads = cfg.n_heads
            self.head_dim = cfg.d_model // cfg.n_heads
            self.q = nn.Linear(cfg.d_model, cfg.d_model, bias=False)
            self.k = nn.Linear(cfg.d_model, cfg.d_model, bias=False)
            self.v = nn.Linear(cfg.d_model, cfg.d_model, bias=False)
            self.o = nn.Linear(cfg.d_model, cfg.d_model, bias=False)
            self.dropout = nn.Dropout(cfg.dropout)

        def _rope(self, x, positions):
            half = self.head_dim // 2
            inv = torch.pow(
                torch.tensor(10000.0, device=x.device, dtype=torch.float32),
                -torch.arange(0, self.head_dim, 2, device=x.device, dtype=torch.float32) / self.head_dim,
            )
            angles = positions.float().unsqueeze(-1) * inv.unsqueeze(0)
            cos = angles.cos()[None, None, :, :]
            sin = angles.sin()[None, None, :, :]
            x1, x2 = x[..., :half].float(), x[..., half:].float()
            return torch.cat((x1 * cos - x2 * sin, x1 * sin + x2 * cos), dim=-1).to(dtype=x.dtype)

        def forward(self, x):
            batch, length, _ = x.shape
            q = self.q(x).view(batch, length, self.heads, self.head_dim).transpose(1, 2)
            k = self.k(x).view(batch, length, self.heads, self.head_dim).transpose(1, 2)
            v = self.v(x).view(batch, length, self.heads, self.head_dim).transpose(1, 2)
            pos = torch.arange(length, device=x.device)
            q, k = self._rope(q, pos), self._rope(k, pos)
            scores = (q.float() @ k.float().transpose(-2, -1)) / math.sqrt(self.head_dim)
            causal = torch.triu(torch.ones(length, length, device=x.device, dtype=torch.bool), diagonal=1)
            scores = scores.masked_fill(causal, float("-inf"))
            weights = torch.softmax(scores, dim=-1).to(dtype=v.dtype)
            weights = self.dropout(weights)
            value = (weights @ v).transpose(1, 2).contiguous().view(batch, length, cfg.d_model)
            return self.o(value)

    class Block(nn.Module):
        def __init__(self):
            super().__init__()
            self.n1 = RMSNorm(cfg.d_model)
            self.attn = CausalSelfAttention()
            self.n2 = RMSNorm(cfg.d_model)
            self.fc1 = nn.Linear(cfg.d_model, cfg.d_ff, bias=False)
            self.fc2 = nn.Linear(cfg.d_ff, cfg.d_model, bias=False)
            self.dropout = nn.Dropout(cfg.dropout)

        def forward(self, x):
            x = x + self.dropout(self.attn(self.n1(x)))
            x = x + self.dropout(self.fc2(F.gelu(self.fc1(self.n2(x)))))
            return x

    class DRAKTransformer(nn.Module):
        def __init__(self):
            super().__init__()
            self.token_embedding = nn.Embedding(cfg.vocab_size, cfg.d_model)
            self.blocks = nn.ModuleList([Block() for _ in range(cfg.n_layers)])
            self.final_norm = RMSNorm(cfg.d_model)
            self.lm_head = nn.Linear(cfg.d_model, cfg.vocab_size, bias=False)
            self.lm_head.weight = self.token_embedding.weight
            self.apply(self._init)

        @staticmethod
        def _init(module):
            if isinstance(module, nn.Linear):
                nn.init.normal_(module.weight, mean=0.0, std=0.02)
                if module.bias is not None:
                    nn.init.zeros_(module.bias)
            elif isinstance(module, nn.Embedding):
                nn.init.normal_(module.weight, mean=0.0, std=0.02)

        def forward(self, tokens):
            if tokens.ndim != 2:
                raise ValueError("tokens must have shape [batch, time]")
            if tokens.shape[1] > cfg.context:
                raise ValueError("input exceeds configured context length")
            x = self.token_embedding(tokens)
            for block in self.blocks:
                x = block(x)
            return self.lm_head(self.final_norm(x))

    model = DRAKTransformer()
    return model


def count_parameters(model) -> int:
    return sum(p.numel() for p in model.parameters())


def _atomic_torch_save(torch, obj, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    torch.save(obj, tmp)
    os.replace(tmp, path)


def _sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _read_manifest(path: Path) -> list[dict]:
    raw = json.loads(path.read_text(encoding="utf-8"))
    sources = raw.get("sources") if isinstance(raw, dict) else raw
    if not isinstance(sources, list) or not sources:
        raise ValueError("training manifest must contain a non-empty 'sources' array")
    for src in sources:
        if not isinstance(src, dict) or not src.get("id") or not src.get("path"):
            raise ValueError("every source needs id and path")
        p = Path(src["path"])
        if not p.is_absolute():
            src["path"] = str((path.parent / p).resolve())
    return sources


def _eligible_sources(sources: list[dict], approvals: set[str]) -> list[dict]:
    """Return only sources allowed by the licence/privacy gate; rejected paths are never opened or hashed."""
    return [src for src in sources if data_policy.check_source(src, approvals) is None]


def render_training_conversation(messages) -> str:
    """Render a checked system/user/assistant transcript using dedicated DRAK control tokens."""
    if not isinstance(messages, list) or not 2 <= len(messages) <= 64:
        raise ValueError("conversation must contain 2 to 64 messages")
    rendered = []
    expected_role = "user"
    has_user = False
    has_assistant = False
    total_chars = 0
    for index, message in enumerate(messages):
        if not isinstance(message, dict):
            raise ValueError("conversation message must be an object")
        role = message.get("role")
        content = message.get("content")
        if role not in ("system", "user", "assistant"):
            raise ValueError("conversation role must be system, user or assistant")
        if not isinstance(content, str) or not content.strip() or len(content) > 20000:
            raise ValueError("conversation message content is empty or too large")
        total_chars += len(content)
        if total_chars > 100000:
            raise ValueError("conversation exceeds the 100000 character limit")
        if role == "system":
            if index != 0:
                raise ValueError("system message is only allowed at the beginning")
        elif role == "user":
            if expected_role != "user":
                raise ValueError("conversation must alternate user and assistant messages")
            expected_role = "assistant"
            has_user = True
        else:
            if expected_role != "assistant":
                raise ValueError("assistant message must follow a user message")
            expected_role = "user"
            has_assistant = True
        # Prevent message contents from injecting structural control tokens.
        for special in ("<|user|>", "<|assistant|>", "<|system|>", "<eos>", "<bos>"):
            content = content.replace(special, special.replace("<", "&lt;").replace(">", "&gt;"))
        rendered.append({"system": "<|system|>", "user": "<|user|>", "assistant": "<|assistant|>"}[role] + content + "\n")
    if not has_user or not has_assistant or expected_role != "user" or messages[-1].get("role") != "assistant":
        raise ValueError("conversation must end with an assistant response")
    return "".join(rendered)

def _documents_for(source: dict) -> Iterable[str]:
    path = Path(source["path"])
    if not path.is_file():
        raise FileNotFoundError(f"training source does not exist: {source['id']}")
    # One line = one document. This keeps memory use bounded during file reading.
    with path.open("r", encoding="utf-8") as f:
        for line_number, line in enumerate(f, 1):
            text = line.strip()
            if not text:
                continue
            if source.get("kind") == "chat_jsonl":
                try:
                    payload = json.loads(text)
                    messages = payload.get("messages") if isinstance(payload, dict) else payload
                    yield render_training_conversation(messages)
                except (ValueError, TypeError, json.JSONDecodeError) as exc:
                    raise ValueError(f"invalid chat_jsonl source {source['id']} at line {line_number}: {type(exc).__name__}") from exc
            else:
                yield text


def _write_token_stream(path, docs: list[str], tokenizer: BPE) -> int:
    # Accept a plain string or pathlib.Path from callers and normalize once.
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    count = 0
    with path.open("wb") as out:
        for doc in docs:
            tokens = tokenizer.encode(doc + "\n", eos=True)
            if tokens:
                arr = np.asarray(tokens, dtype=np.int32)
                arr.tofile(out)
                count += len(arr)
    return count


def _sample_batch(memmap, batch_size: int, context: int, rng: np.random.Generator, device, torch):
    high = len(memmap) - context - 1
    if high <= 0:
        raise ValueError(f"token split requires at least {context + 2} tokens; found {len(memmap)}")
    starts = rng.integers(0, high, size=batch_size)
    x = np.stack([np.asarray(memmap[s:s + context], dtype=np.int64) for s in starts])
    y = np.stack([np.asarray(memmap[s + 1:s + context + 1], dtype=np.int64) for s in starts])
    return (
        torch.as_tensor(x, dtype=torch.long, device=device),
        torch.as_tensor(y, dtype=torch.long, device=device),
    )


def evaluate(model, tokens, cfg: TorchConfig, batch_size: int, batches: int, device, torch, F, seed: int = 17):
    model.eval()
    rng = np.random.default_rng(seed)
    total_loss = 0.0
    total_tokens = 0
    with torch.inference_mode():
        for _ in range(batches):
            x, y = _sample_batch(tokens, batch_size, cfg.context, rng, device, torch)
            logits = model(x)
            loss = F.cross_entropy(logits.reshape(-1, cfg.vocab_size), y.reshape(-1), reduction="sum")
            total_loss += float(loss.item())
            total_tokens += int(y.numel())
    model.train()
    mean = total_loss / max(total_tokens, 1)
    return {"loss": mean, "perplexity": math.exp(min(mean, 20.0)), "tokens": total_tokens}


def train_from_manifest(
    manifest_path: str,
    output_dir: str,
    *,
    vocab_size: int = 8192,
    d_model: int = 512,
    n_layers: int = 8,
    n_heads: int = 8,
    d_ff: int = 2048,
    context: int = 1024,
    steps: int = 10_000,
    batch_size: int = 4,
    learning_rate: float = 3e-4,
    warmup_steps: int = 200,
    weight_decay: float = 0.1,
    grad_clip: float = 1.0,
    eval_every: int = 500,
    checkpoint_every: int = 500,
    eval_batches: int = 20,
    seed: int = 1234,
    device_name: str = "cuda",
    approved_source_ids: Iterable[str] = (),
    allow_private_sources: Iterable[str] = (),
    resume: bool = False,
    stop_at: int | None = None,
) -> dict:
    """Train from random init; exact resume binds model, optimizer, RNG, corpus and settings."""
    torch, nn, F = _require_torch()
    if steps <= 0 or batch_size <= 0 or eval_every <= 0:
        raise ValueError("steps, batch_size, and eval_every must be positive")
    if checkpoint_every < 0 or eval_batches <= 0:
        raise ValueError("checkpoint_every cannot be negative and eval_batches must be positive")
    if learning_rate <= 0 or grad_clip <= 0 or weight_decay < 0 or warmup_steps < 0:
        raise ValueError("invalid optimizer/schedule settings")
    if device_name.startswith("cuda") and not torch.cuda.is_available():
        raise RuntimeError("CUDA was requested but this PyTorch installation has no available CUDA device")
    device = torch.device(device_name)
    stop_step = steps if stop_at is None else int(stop_at)
    if not 1 <= stop_step <= steps:
        raise ValueError("stop_at must be between 1 and total steps")

    output = Path(output_dir)
    output.mkdir(parents=True, exist_ok=True)
    resume_path = output / "resume.pt"
    if not resume and resume_path.exists():
        raise RuntimeError("resume.pt already exists; use --resume or a new output directory")
    sources = _read_manifest(Path(manifest_path))
    approvals = set(approved_source_ids) | set(allow_private_sources)
    # Apply the licence/privacy gate BEFORE opening or hashing any source file.
    eligible_sources = _eligible_sources(sources, approvals)
    source_hashes = {src["id"]: _sha256(Path(src["path"])) for src in eligible_sources}
    splits, data_report = data_policy.prepare(sources, _documents_for, approvals=approvals)
    used_sources = [src for src in eligible_sources if src["id"] in data_report["sources"]]
    if not splits["train"] or not splits["val"] or not splits["test"]:
        raise ValueError(
            "training, validation, and test documents are required; add sufficient licensed documents "
            "so deterministic splits are non-empty"
        )
    for src in used_sources:
        if _sha256(Path(src["path"])) != source_hashes[src["id"]]:
            raise RuntimeError("training source changed while being prepared: " + src["id"])

    tokenizer_path = output / "tokenizer.json"
    if resume:
        if not tokenizer_path.is_file():
            raise RuntimeError("--resume refused: tokenizer.json is missing")
        tokenizer = BPE.load(str(tokenizer_path))
    else:
        tokenizer = BPE.train(splits["train"], vocab_size)
        tokenizer.save(str(tokenizer_path))

    train_path = output / "train_tokens.bin"
    val_path = output / "val_tokens.bin"
    test_path = output / "test_tokens.bin"
    train_count = _write_token_stream(train_path, splits["train"], tokenizer)
    val_count = _write_token_stream(val_path, splits["val"], tokenizer)
    test_count = _write_token_stream(test_path, splits["test"], tokenizer)
    train_tokens = np.memmap(train_path, dtype=np.int32, mode="r")
    val_tokens = np.memmap(val_path, dtype=np.int32, mode="r")
    test_tokens = np.memmap(test_path, dtype=np.int32, mode="r")

    cfg = TorchConfig(vocab_size=tokenizer.vocab_size, d_model=d_model, n_layers=n_layers,
                      n_heads=n_heads, d_ff=d_ff, context=context)
    cfg.validate()
    tokenizer_sha = _sha256(tokenizer_path)
    token_hashes = {
        "train": _sha256(train_path),
        "validation": _sha256(val_path),
        "test": _sha256(test_path),
    }
    training_contract = {
        "sources": [
            {k: src.get(k) for k in ("id", "license", "license_verified", "license_evidence", "rights_training", "origin", "kind")}
            | {"file_sha256": source_hashes[src["id"]]}
            for src in used_sources
        ],
        "config": asdict(cfg),
        "tokenizer_sha256": tokenizer_sha,
        "token_hashes": token_hashes,
        "steps": int(steps),
        "batch_size": int(batch_size),
        "learning_rate": float(learning_rate),
        "warmup_steps": int(warmup_steps),
        "weight_decay": float(weight_decay),
        "grad_clip": float(grad_clip),
        "eval_every": int(eval_every),
        "eval_batches": int(eval_batches),
        "seed": int(seed),
        "device": str(device),
    }
    signature = hashlib.sha256(
        json.dumps(training_contract, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    ).hexdigest()

    model = build_model(cfg, seed=seed).to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=learning_rate, weight_decay=weight_decay, betas=(0.9, 0.95))
    rng = np.random.default_rng(seed + 1)
    start_step = 0
    best_val = float("inf")
    best_eval = None
    checkpoint_path = output / "drak-llm-from-scratch.pt"
    if resume:
        if not resume_path.is_file():
            raise RuntimeError("--resume refused: resume.pt is missing")
        saved = torch.load(resume_path, map_location="cpu", weights_only=True)
        if saved.get("format") != "drak-llm-resume-v1":
            raise RuntimeError("--resume refused: unsupported resume checkpoint format")
        if saved.get("training_signature") != signature:
            raise RuntimeError("--resume refused: source data, tokenizer, model, schedule or training settings changed")
        if saved.get("config") != asdict(cfg):
            raise RuntimeError("--resume refused: model configuration changed")
        start_step = int(saved.get("completed_step", 0))
        if not 0 < start_step <= steps or start_step > stop_step:
            raise RuntimeError("--resume refused: checkpoint step is outside the requested remaining training schedule")
        model.load_state_dict(saved["model_state"], strict=True)
        optimizer.load_state_dict(saved["optimizer_state"])
        rng.bit_generator.state = saved["numpy_rng_state"]
        torch.set_rng_state(saved["torch_rng_state"].cpu())
        if device.type == "cuda" and saved.get("cuda_rng_states") is not None:
            torch.cuda.set_rng_state_all(saved["cuda_rng_states"])
        best_val = float(saved.get("best_validation_loss", float("inf")))
        best_eval = saved.get("best_validation")
        if not checkpoint_path.is_file():
            raise RuntimeError("--resume refused: best validation checkpoint is missing")
    else:
        torch.manual_seed(seed)
        if device.type == "cuda":
            torch.cuda.manual_seed_all(seed)

    log_path = output / "training.jsonl"
    started_at = time.time()
    log_mode = "a" if resume else "w"

    def save_resume(completed_step: int) -> None:
        payload = {
            "format": "drak-llm-resume-v1",
            "training_signature": signature,
            "config": asdict(cfg),
            "completed_step": int(completed_step),
            "model_state": model.state_dict(),
            "optimizer_state": optimizer.state_dict(),
            "numpy_rng_state": rng.bit_generator.state,
            "torch_rng_state": torch.get_rng_state(),
            "cuda_rng_states": torch.cuda.get_rng_state_all() if device.type == "cuda" else None,
            "best_validation_loss": best_val,
            "best_validation": best_eval,
        }
        _atomic_torch_save(torch, payload, resume_path)

    with log_path.open(log_mode, encoding="utf-8") as log:
        for step in range(start_step + 1, stop_step + 1):
            model.train()
            lr = learning_rate * min(step / max(warmup_steps, 1), 1.0)
            if step > warmup_steps:
                progress = (step - warmup_steps) / max(steps - warmup_steps, 1)
                lr *= 0.1 + 0.9 * 0.5 * (1 + math.cos(math.pi * min(progress, 1.0)))
            for group in optimizer.param_groups:
                group["lr"] = lr

            x, y = _sample_batch(train_tokens, batch_size, context, rng, device, torch)
            logits = model(x)
            loss = F.cross_entropy(logits.reshape(-1, cfg.vocab_size), y.reshape(-1))
            if not torch.isfinite(loss):
                raise FloatingPointError(f"non-finite training loss at step {step}")
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), grad_clip)
            optimizer.step()

            if step % 10 == 0 or step == 1:
                entry = {"step": step, "train_loss": float(loss.item()), "learning_rate": lr,
                         "elapsed_seconds": round(time.time() - started_at, 1)}
                log.write(json.dumps(entry, ensure_ascii=False) + "\n")
                log.flush()

            if step % eval_every == 0 or step == stop_step:
                validation = evaluate(model, val_tokens, cfg, batch_size, eval_batches, device, torch, F, seed + step)
                log.write(json.dumps({"step": step, "validation": validation}, ensure_ascii=False) + "\n")
                log.flush()
                if validation["loss"] < best_val:
                    best_val = validation["loss"]
                    best_eval = validation
                    best_payload = {
                        "format": "drak-llm-pytorch",
                        "version": 1,
                        "config": asdict(cfg),
                        "model_state": model.state_dict(),
                        "weights_origin": "random-init",
                        "pretrained_weights_used": False,
                        "third_party_model_outputs_used": False,
                        "training_seed": seed,
                        "step": step,
                        "validation": validation,
                    }
                    _atomic_torch_save(torch, best_payload, checkpoint_path)

            if checkpoint_every and step % checkpoint_every == 0:
                step_path = output / ("checkpoint-step-" + str(step).zfill(8) + ".pt")
                step_payload = {
                    "format": "drak-llm-pytorch",
                    "version": 1,
                    "config": asdict(cfg),
                    "model_state": model.state_dict(),
                    "weights_origin": "random-init",
                    "pretrained_weights_used": False,
                    "third_party_model_outputs_used": False,
                    "training_seed": seed,
                    "step": step,
                    "validation": best_eval,
                }
                _atomic_torch_save(torch, step_payload, step_path)
                log.write(json.dumps({"checkpoint_step": step, "checkpoint": step_path.name}, ensure_ascii=False) + "\n")
                log.flush()
                save_resume(step)

        # Always persist the final completed step, including a deliberate halfway stop.
        save_resume(stop_step)

    if stop_step < steps:
        partial = {
            "status": "PARTIAL_RESUMABLE",
            "completed_step": stop_step,
            "total_steps": steps,
            "training_signature": signature,
            "resume_checkpoint": str(resume_path),
            "best_validation": best_eval,
            "usable_as_assistant": False,
        }
        (output / "partial-training.json").write_text(json.dumps(partial, ensure_ascii=False, indent=2), encoding="utf-8")
        return partial

    best_payload = torch.load(checkpoint_path, map_location=device, weights_only=True)
    model.load_state_dict(best_payload["model_state"], strict=True)
    model.eval()
    test_eval = evaluate(model, test_tokens, cfg, batch_size, eval_batches, device, torch, F, seed + 999)
    checkpoint_sha = _sha256(checkpoint_path)
    tokenizer_sha = _sha256(tokenizer_path)
    source_provenance = []
    for src in used_sources:
        source_provenance.append({
            "id": src["id"],
            "license": src.get("license", ""),
            "license_verified": bool(src.get("license_verified", False)),
            "license_evidence": src.get("license_evidence", ""),
            "license_evidence_sha256": hashlib.sha256(str(src.get("license_evidence", "")).encode("utf-8")).hexdigest(),
            "rights_training": bool(src.get("rights_training", False)),
            "origin": src.get("origin", "unknown"),
            "kind": src.get("kind", "unspecified"),
            "file_sha256": source_hashes[src["id"]],
        })
    model_card = {
        "name": "DRAK LLM",
        "format": "drak-llm-pytorch",
        "version": 1,
        "weights_origin": "random-init",
        "pretrained_weights_used": False,
        "third_party_model_outputs_used": False,
        "parameters": count_parameters(model),
        "config": asdict(cfg),
        "training": {
            **{k: training_contract[k] for k in ("steps", "batch_size", "learning_rate", "warmup_steps", "weight_decay", "grad_clip", "seed", "device")},
            "resumed_from_step": start_step,
            "finished_step": steps,
            "sampled_token_positions_estimate": int(steps * batch_size * context),
            "approx_train_corpus_passes": round((steps * batch_size * context) / max(train_count, 1), 3),
        },
        "data": data_report,
        "source_provenance": source_provenance,
        "token_counts": {"train": train_count, "validation": val_count, "test": test_count},
        "validation": best_eval,
        "test": test_eval,
        "checkpoint_sha256": checkpoint_sha,
        "tokenizer_sha256": tokenizer_sha,
        "capability_suites": {k: "NOT_RUN" for k in (
            "arabic_chat", "egyptian_dialect", "reasoning", "summarize", "code", "refusal_safety"
        )},
        "usable_as_assistant": False,
        "activation_status": "NOT_ELIGIBLE_CAPABILITY_EVALUATION_REQUIRED",
        "created_at": int(time.time()),
    }
    (output / "model-card.json").write_text(json.dumps(model_card, ensure_ascii=False, indent=2), encoding="utf-8")
    return model_card


def _encode_assistant_only(messages: list[dict], tokenizer: BPE) -> tuple[list[int], list[int]]:
    """Encode a chat conversation and mark only assistant response tokens as loss targets.

    Role markers and user/system content are context only. Assistant text, its
    terminating newline, and EOS are the only supervised targets.
    """
    if not isinstance(messages, list) or not 2 <= len(messages) <= 64:
        raise ValueError("conversation must contain 2 to 64 messages")
    tokens = [tokenizer.special("<bos>")]
    target_mask = [0]
    expected_role = "user"
    has_user = False
    has_assistant = False
    total_chars = 0
    special_tokens = ("<|user|>", "<|assistant|>", "<|system|>", "<eos>", "<bos>")
    for index, message in enumerate(messages):
        if not isinstance(message, dict):
            raise ValueError("conversation message must be an object")
        role = message.get("role")
        text = message.get("content")
        if role not in ("system", "user", "assistant"):
            raise ValueError("conversation role must be system/user/assistant")
        if not isinstance(text, str) or not text.strip() or len(text) > 20_000:
            raise ValueError("conversation content is empty or too large")
        total_chars += len(text)
        if total_chars > 100_000:
            raise ValueError("conversation exceeds the 100000 character limit")
        if role == "system":
            if index != 0:
                raise ValueError("system message is only allowed at the beginning")
        elif role == "user":
            if expected_role != "user":
                raise ValueError("conversation must alternate user and assistant messages")
            expected_role = "assistant"
            has_user = True
        else:
            if expected_role != "assistant":
                raise ValueError("assistant message must follow a user message")
            expected_role = "user"
            has_assistant = True

        for special in special_tokens:
            text = text.replace(special, special.replace("<", "&lt;").replace(">", "&gt;"))
        marker = {"system": "<|system|>", "user": "<|user|>", "assistant": "<|assistant|>"}[role]
        tokens.append(tokenizer.special(marker))
        target_mask.append(0)
        body = tokenizer.encode(text + "\n")
        body_mask = 1 if role == "assistant" else 0
        tokens.extend(body)
        target_mask.extend([body_mask] * len(body))
        if role == "assistant":
            tokens.append(tokenizer.special("<eos>"))
            target_mask.append(1)

    if not has_user or not has_assistant or expected_role != "user" or messages[-1].get("role") != "assistant":
        raise ValueError("conversation must end with an assistant response")
    if not any(target_mask):
        raise ValueError("conversation has no assistant response tokens")
    return tokens, target_mask


def _read_chat_jsonl_documents(source: dict) -> Iterable[str]:
    """Read reviewed chat JSONL as canonical message arrays for deterministic splitting."""
    path = Path(source["path"])
    if not path.is_file():
        raise FileNotFoundError(f"training source does not exist: {source['id']}")
    with path.open("r", encoding="utf-8") as stream:
        for line_number, line in enumerate(stream, 1):
            if not line.strip():
                continue
            try:
                row = json.loads(line)
                messages = row.get("messages") if isinstance(row, dict) else None
                # Validate role order, lengths, and structural marker escaping now.
                render_training_conversation(messages)
                yield json.dumps(messages, ensure_ascii=False, separators=(",", ":"))
            except (ValueError, TypeError, json.JSONDecodeError) as exc:
                raise ValueError(
                    f"invalid chat_jsonl source {source['id']} at line {line_number}: {type(exc).__name__}"
                ) from exc


def _write_assistant_masked_streams(
    token_path: str | Path,
    mask_path: str | Path,
    documents: list[str],
    tokenizer: BPE,
) -> tuple[int, int]:
    token_path, mask_path = Path(token_path), Path(mask_path)
    token_path.parent.mkdir(parents=True, exist_ok=True)
    mask_path.parent.mkdir(parents=True, exist_ok=True)
    token_count = 0
    target_count = 0
    with token_path.open("wb") as token_file, mask_path.open("wb") as mask_file:
        for document in documents:
            messages = json.loads(document)
            tokens, mask = _encode_assistant_only(messages, tokenizer)
            token_array = np.asarray(tokens, dtype=np.int32)
            mask_array = np.asarray(mask, dtype=np.uint8)
            token_array.tofile(token_file)
            mask_array.tofile(mask_file)
            token_count += len(token_array)
            target_count += int(mask_array.sum())
    if token_count <= 0 or target_count <= 0:
        raise ValueError("assistant-only stream or assistant target mask is empty")
    return token_count, target_count


def _sample_masked_batch(tokens, masks, batch_size: int, context: int, rng, device, torch):
    high = len(tokens) - context - 1
    if high <= 0 or len(masks) != len(tokens):
        raise ValueError(f"masked token split requires at least {context + 2} aligned tokens")
    for _ in range(30):
        starts = rng.integers(0, high, size=batch_size)
        x = np.stack([np.asarray(tokens[s:s + context], dtype=np.int64) for s in starts])
        y = np.stack([np.asarray(tokens[s + 1:s + context + 1], dtype=np.int64) for s in starts])
        mask = np.stack([np.asarray(masks[s + 1:s + context + 1], dtype=np.float32) for s in starts])
        if float(mask.sum()) > 0:
            return (
                torch.as_tensor(x, dtype=torch.long, device=device),
                torch.as_tensor(y, dtype=torch.long, device=device),
                torch.as_tensor(mask, dtype=torch.float32, device=device),
            )
    raise ValueError("could not sample a batch containing assistant response targets")


def evaluate_assistant_only(model, tokens, masks, cfg: TorchConfig, batch_size: int,
                            batches: int, device, torch, F, seed: int = 17):
    model.eval()
    rng = np.random.default_rng(seed)
    total_loss = 0.0
    total_targets = 0
    with torch.inference_mode():
        for _ in range(batches):
            x, y, mask = _sample_masked_batch(tokens, masks, batch_size, cfg.context, rng, device, torch)
            logits = model(x)
            per_token = F.cross_entropy(
                logits.reshape(-1, cfg.vocab_size),
                y.reshape(-1),
                reduction="none",
            ).reshape_as(mask)
            selected = float(mask.sum().item())
            total_loss += float((per_token * mask).sum().item())
            total_targets += int(selected)
    model.train()
    mean = total_loss / max(total_targets, 1)
    return {"assistant_token_loss": mean, "perplexity": math.exp(min(mean, 20.0)), "assistant_targets": total_targets}


def train_sft_from_manifest(
    base_checkpoint_path: str,
    tokenizer_path: str,
    manifest_path: str,
    output_dir: str,
    *,
    steps: int = 2_000,
    batch_size: int = 4,
    learning_rate: float = 5e-5,
    warmup_steps: int = 50,
    weight_decay: float = 0.01,
    grad_clip: float = 1.0,
    eval_every: int = 100,
    checkpoint_every: int = 100,
    eval_batches: int = 10,
    seed: int = 4321,
    device_name: str = "cpu",
    resume: bool = False,
    stop_at: int | None = None,
) -> dict:
    """Continue a random-init DRAK checkpoint using assistant-only masked dialogue loss."""
    torch, _, F = _require_torch()
    if steps <= 0 or batch_size <= 0 or eval_every <= 0 or eval_batches <= 0:
        raise ValueError("steps, batch_size, eval_every and eval_batches must be positive")
    if checkpoint_every < 0 or learning_rate <= 0 or warmup_steps < 0 or weight_decay < 0 or grad_clip <= 0:
        raise ValueError("invalid SFT optimizer or schedule settings")
    if device_name.startswith("cuda") and not torch.cuda.is_available():
        raise RuntimeError("CUDA requested but unavailable")
    device = torch.device(device_name)
    stop_step = steps if stop_at is None else int(stop_at)
    if not 1 <= stop_step <= steps:
        raise ValueError("stop_at must be between 1 and total steps")

    base_path = Path(base_checkpoint_path)
    tokenizer_file = Path(tokenizer_path)
    manifest_file = Path(manifest_path)
    if not base_path.is_file() or not tokenizer_file.is_file():
        raise FileNotFoundError("base checkpoint and tokenizer must both exist")
    base_sha = _sha256(base_path)
    tokenizer_sha = _sha256(tokenizer_file)
    base_card_path = base_path.parent / "model-card.json"
    if not base_card_path.is_file():
        raise FileNotFoundError("base model-card.json is required to pair checkpoint and tokenizer provenance")
    base_card = json.loads(base_card_path.read_text(encoding="utf-8"))
    if base_card.get("checkpoint_sha256") != base_sha:
        raise ValueError("base checkpoint SHA-256 does not match its model card")
    if base_card.get("tokenizer_sha256") != tokenizer_sha:
        raise ValueError("base tokenizer SHA-256 does not match its model card")
    if base_card.get("weights_origin") != "random-init" or base_card.get("pretrained_weights_used") is not False:
        raise ValueError("base model card does not identify random-init DRAK weights")
    if base_card.get("usable_as_assistant") is not False:
        raise ValueError("base model card must remain a non-activated experimental checkpoint")
    base_payload = torch.load(base_path, map_location="cpu", weights_only=True)
    if base_payload.get("format") != "drak-llm-pytorch":
        raise ValueError("base checkpoint format is not DRAK PyTorch")
    if base_payload.get("weights_origin") != "random-init" or base_payload.get("pretrained_weights_used") is not False:
        raise ValueError("SFT base must be a verified random-init DRAK checkpoint")
    if base_payload.get("third_party_model_outputs_used") is not False:
        raise ValueError("SFT base provenance includes unapproved third-party model outputs")
    cfg = TorchConfig(**base_payload["config"])
    cfg.validate()
    tokenizer = BPE.load(str(tokenizer_file))
    if tokenizer.vocab_size != cfg.vocab_size:
        raise ValueError("base tokenizer vocabulary does not match the base model")
    output = Path(output_dir)
    output.mkdir(parents=True, exist_ok=True)
    resume_path = output / "sft-resume.pt"
    checkpoint_path = output / "drak-llm-sft.pt"
    if not resume and resume_path.exists():
        raise RuntimeError("sft-resume.pt already exists; use --resume or a new output directory")

    sources = _read_manifest(manifest_file)
    if any(source.get("kind") != "chat_jsonl" for source in sources):
        raise ValueError("assistant-only SFT accepts chat_jsonl sources only")
    approvals: set[str] = set()
    eligible_sources = _eligible_sources(sources, approvals)
    if len(eligible_sources) != len(sources):
        raise ValueError("one or more SFT sources failed the verified licence/privacy gate")
    source_hashes = {source["id"]: _sha256(Path(source["path"])) for source in eligible_sources}
    splits, data_report = data_policy.prepare(sources, _read_chat_jsonl_documents, approvals=approvals)
    used_sources = [source for source in eligible_sources if source["id"] in data_report["sources"]]
    for source in used_sources:
        if _sha256(Path(source["path"])) != source_hashes[source["id"]]:
            raise RuntimeError("SFT source changed while being prepared: " + source["id"])
    if not used_sources or not splits["train"] or not splits["val"] or not splits["test"]:
        raise ValueError("SFT requires licensed chat sources with non-empty train/validation/test conversation splits")
    for source in used_sources:
        if _sha256(Path(source["path"])) != source_hashes[source["id"]]:
            raise RuntimeError("SFT source changed while being prepared: " + source["id"])

    stream_counts = {}
    streams = {}
    for split_name in ("train", "val", "test"):
        token_path = output / f"{split_name}_tokens.bin"
        mask_path = output / f"{split_name}_assistant_mask.bin"
        token_count, target_count = _write_assistant_masked_streams(
            token_path, mask_path, splits[split_name], tokenizer
        )
        if target_count <= 0:
            raise ValueError(f"{split_name} SFT split has no assistant targets")
        tokens = np.memmap(token_path, dtype=np.int32, mode="r")
        masks = np.memmap(mask_path, dtype=np.uint8, mode="r")
        if len(tokens) != len(masks):
            raise ValueError(f"{split_name} token/mask streams are not aligned")
        streams[split_name] = (tokens, masks)
        stream_counts[split_name] = {"tokens": token_count, "assistant_targets": target_count}

    source_provenance = [{
        "id": source["id"],
        "license": source.get("license", ""),
        "license_verified": bool(source.get("license_verified", False)),
        "license_evidence": source.get("license_evidence", ""),
        "license_evidence_sha256": hashlib.sha256(str(source.get("license_evidence", "")).encode("utf-8")).hexdigest(),
        "origin": source.get("origin", "unknown"),
        "kind": source.get("kind", "unspecified"),
        "role_mapping": source.get("role_mapping"),
        "file_sha256": source_hashes[source["id"]],
    } for source in used_sources]
    stream_hashes = {}
    for split_name in ("train", "val", "test"):
        stream_hashes[split_name] = {
            "tokens": _sha256(output / f"{split_name}_tokens.bin"),
            "mask": _sha256(output / f"{split_name}_assistant_mask.bin"),
        }
    training_contract = {
        "base_checkpoint_sha256": base_sha,
        "base_tokenizer_sha256": tokenizer_sha,
        "sources": source_provenance,
        "data_report": data_report,
        "stream_hashes": stream_hashes,
        "config": asdict(cfg),
        "steps": int(steps),
        "batch_size": int(batch_size),
        "learning_rate": float(learning_rate),
        "warmup_steps": int(warmup_steps),
        "weight_decay": float(weight_decay),
        "grad_clip": float(grad_clip),
        "eval_every": int(eval_every),
        "eval_batches": int(eval_batches),
        "seed": int(seed),
        "device": str(device),
        "loss_mask": "assistant-content-newline-eos-only-v1",
    }
    signature = hashlib.sha256(
        json.dumps(training_contract, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    ).hexdigest()

    model = build_model(cfg, seed=seed).to(device)
    model.load_state_dict(base_payload["model_state"], strict=True)
    optimizer = torch.optim.AdamW(model.parameters(), lr=learning_rate, weight_decay=weight_decay, betas=(0.9, 0.95))
    rng = np.random.default_rng(seed + 1)
    start_step = 0
    best_val = float("inf")
    best_eval = None
    train_tokens, train_masks = streams["train"]
    val_tokens, val_masks = streams["val"]
    test_tokens, test_masks = streams["test"]

    if resume:
        if not resume_path.is_file() or not checkpoint_path.is_file():
            raise RuntimeError("--resume refused: SFT resume or best checkpoint is missing")
        saved = torch.load(resume_path, map_location="cpu", weights_only=True)
        if saved.get("format") != "drak-llm-sft-resume-v1":
            raise RuntimeError("--resume refused: unsupported SFT resume format")
        if saved.get("training_signature") != signature:
            raise RuntimeError("--resume refused: base weights, source data, masks, or training settings changed")
        if saved.get("config") != asdict(cfg):
            raise RuntimeError("--resume refused: model configuration changed")
        start_step = int(saved.get("completed_step", 0))
        if not 0 < start_step < stop_step:
            raise RuntimeError("--resume refused: checkpoint step is outside the remaining SFT schedule")
        model.load_state_dict(saved["model_state"], strict=True)
        optimizer.load_state_dict(saved["optimizer_state"])
        rng.bit_generator.state = saved["numpy_rng_state"]
        torch.set_rng_state(saved["torch_rng_state"].cpu())
        if device.type == "cuda" and saved.get("cuda_rng_states") is not None:
            torch.cuda.set_rng_state_all(saved["cuda_rng_states"])
        best_val = float(saved.get("best_validation_loss", float("inf")))
        best_eval = saved.get("best_validation")
    else:
        torch.manual_seed(seed)
        if device.type == "cuda":
            torch.cuda.manual_seed_all(seed)

    log_path = output / "sft-training.jsonl"
    started_at = time.time()
    with log_path.open("a" if resume else "w", encoding="utf-8") as log:
        for step in range(start_step + 1, stop_step + 1):
            model.train()
            lr = learning_rate * min(step / max(warmup_steps, 1), 1.0)
            if step > warmup_steps:
                progress = (step - warmup_steps) / max(steps - warmup_steps, 1)
                lr *= 0.1 + 0.9 * 0.5 * (1 + math.cos(math.pi * min(progress, 1.0)))
            for group in optimizer.param_groups:
                group["lr"] = lr
            x, y, target_mask = _sample_masked_batch(
                train_tokens, train_masks, batch_size, cfg.context, rng, device, torch
            )
            logits = model(x)
            per_token = F.cross_entropy(
                logits.reshape(-1, cfg.vocab_size), y.reshape(-1), reduction="none"
            ).reshape_as(target_mask)
            target_count = target_mask.sum()
            if float(target_count.item()) <= 0:
                raise FloatingPointError("SFT batch has zero assistant targets")
            loss = (per_token * target_mask).sum() / target_count
            if not torch.isfinite(loss):
                raise FloatingPointError(f"non-finite assistant-only SFT loss at step {step}")
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), grad_clip)
            optimizer.step()

            if step % 10 == 0 or step == 1:
                log.write(json.dumps({
                    "step": step, "assistant_token_loss": float(loss.item()),
                    "assistant_targets": int(target_count.item()), "learning_rate": lr,
                    "elapsed_seconds": round(time.time() - started_at, 1),
                }, ensure_ascii=False) + "\n")
                log.flush()

            if step % eval_every == 0 or step == stop_step:
                validation = evaluate_assistant_only(
                    model, val_tokens, val_masks, cfg, batch_size, eval_batches, device, torch, F, seed + step
                )
                log.write(json.dumps({"step": step, "validation": validation}, ensure_ascii=False) + "\n")
                log.flush()
                if validation["assistant_token_loss"] < best_val:
                    best_val = validation["assistant_token_loss"]
                    best_eval = validation
                    _atomic_torch_save(torch, {
                        "format": "drak-llm-pytorch",
                        "version": 1,
                        "config": asdict(cfg),
                        "model_state": model.state_dict(),
                        "weights_origin": "random-init",
                        "pretrained_weights_used": False,
                        "third_party_model_outputs_used": False,
                        "training_phase": "assistant-only-supervised-dialogue",
                        "base_checkpoint_sha256": base_sha,
                        "tokenizer_sha256": tokenizer_sha,
                        "training_seed": seed,
                        "step": step,
                        "validation": validation,
                        "loss_mask": "assistant-content-newline-eos-only-v1",
                    }, checkpoint_path)

            if checkpoint_every and step % checkpoint_every == 0:
                _atomic_torch_save(torch, {
                    "format": "drak-llm-sft-resume-v1",
                    "training_signature": signature,
                    "config": asdict(cfg),
                    "completed_step": int(step),
                    "model_state": model.state_dict(),
                    "optimizer_state": optimizer.state_dict(),
                    "numpy_rng_state": rng.bit_generator.state,
                    "torch_rng_state": torch.get_rng_state(),
                    "cuda_rng_states": torch.cuda.get_rng_state_all() if device.type == "cuda" else None,
                    "best_validation_loss": best_val,
                    "best_validation": best_eval,
                }, resume_path)
                log.write(json.dumps({"checkpoint_step": step}, ensure_ascii=False) + "\n")
                log.flush()

        _atomic_torch_save(torch, {
            "format": "drak-llm-sft-resume-v1",
            "training_signature": signature,
            "config": asdict(cfg),
            "completed_step": int(stop_step),
            "model_state": model.state_dict(),
            "optimizer_state": optimizer.state_dict(),
            "numpy_rng_state": rng.bit_generator.state,
            "torch_rng_state": torch.get_rng_state(),
            "cuda_rng_states": torch.cuda.get_rng_state_all() if device.type == "cuda" else None,
            "best_validation_loss": best_val,
            "best_validation": best_eval,
        }, resume_path)

    if stop_step < steps:
        partial = {
            "status": "PARTIAL_RESUMABLE",
            "phase": "assistant-only-supervised-dialogue",
            "completed_step": stop_step,
            "total_steps": steps,
            "training_signature": signature,
            "usable_as_assistant": False,
        }
        (output / "sft-partial.json").write_text(json.dumps(partial, ensure_ascii=False, indent=2), encoding="utf-8")
        return partial

    best_payload = torch.load(checkpoint_path, map_location=device, weights_only=True)
    model.load_state_dict(best_payload["model_state"], strict=True)
    model.eval()
    test_eval = evaluate_assistant_only(
        model, test_tokens, test_masks, cfg, batch_size, eval_batches, device, torch, F, seed + 999
    )
    sft_sha = _sha256(checkpoint_path)
    model_card = {
        "name": "DRAK LLM",
        "format": "drak-llm-pytorch",
        "version": 1,
        "training_phase": "assistant-only-supervised-dialogue",
        "weights_origin": "random-init",
        "pretrained_weights_used": False,
        "third_party_model_outputs_used": False,
        "parameters": count_parameters(model),
        "config": asdict(cfg),
        "base_checkpoint_sha256": base_sha,
        "checkpoint_sha256": sft_sha,
        "tokenizer_sha256": tokenizer_sha,
        "loss_mask": "assistant-content-newline-eos-only-v1",
        "training": {
            "steps": steps,
            "batch_size": batch_size,
            "learning_rate": learning_rate,
            "warmup_steps": warmup_steps,
            "weight_decay": weight_decay,
            "grad_clip": grad_clip,
            "seed": seed,
            "device": str(device),
            "resumed_from_step": start_step,
            "finished_step": steps,
        },
        "data": data_report,
        "source_provenance": source_provenance,
        "dialogue_role_mapping_note": (
            "Each source's role_mapping metadata is retained. For AEConvs, original human Listener "
            "turns are mapped to assistant targets only for role-conditioned continuation; they are "
            "not labelled as originally AI-authored responses."
        ),
        "token_counts": stream_counts,
        "validation": best_eval,
        "test": test_eval,
        "capability_suites": {key: "NOT_RUN" for key in (
            "arabic_chat", "egyptian_dialect", "reasoning", "summarize", "code", "refusal_safety"
        )},
        "usable_as_assistant": False,
        "activation_status": "NOT_ELIGIBLE_CAPABILITY_EVALUATION_REQUIRED",
        "created_at": int(time.time()),
    }
    (output / "sft-model-card.json").write_text(
        json.dumps(model_card, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return model_card

def load_model(checkpoint_path: str, tokenizer_path: str, device_name: str = "cpu"):
    """Load only a DRAK-format checkpoint; rejects metadata that claims pretrained or unknown weights."""
    torch, _, _ = _require_torch()
    payload = torch.load(checkpoint_path, map_location="cpu", weights_only=True)
    if payload.get("format") != "drak-llm-pytorch":
        raise ValueError("unsupported checkpoint format")
    if (
        payload.get("weights_origin") != "random-init"
        or payload.get("pretrained_weights_used") is not False
        or payload.get("third_party_model_outputs_used") is not False
    ):
        raise ValueError("checkpoint provenance does not meet the DRAK from-scratch/no-third-party-outputs requirement")
    cfg = TorchConfig(**payload["config"])
    model = build_model(cfg, seed=payload.get("training_seed", 0))
    model.load_state_dict(payload["model_state"], strict=True)
    model.to(torch.device(device_name)).eval()
    tokenizer = BPE.load(tokenizer_path)
    if tokenizer.vocab_size != cfg.vocab_size:
        raise ValueError("tokenizer and model vocabulary sizes differ")
    return model, cfg, tokenizer


def generate(model, cfg: TorchConfig, tokenizer: BPE, prompt: str, max_new_tokens: int = 128,
             temperature: float = 0.7, top_k: int = 40, device_name: str = "cpu", seed: int = 0) -> str:
    torch, _, _ = _require_torch()
    if not 1 <= max_new_tokens <= 1024:
        raise ValueError("max_new_tokens must be between 1 and 1024")
    if temperature < 0:
        raise ValueError("temperature cannot be negative")
    ids = tokenizer.encode(prompt, bos=True)
    device = torch.device(device_name)
    x = torch.tensor(ids[-cfg.context:], dtype=torch.long, device=device).unsqueeze(0)
    generated = []
    generator = torch.Generator(device=device).manual_seed(seed)
    with torch.inference_mode():
        for _ in range(max_new_tokens):
            logits = model(x)[:, -1, :].float()[0]
            if temperature == 0:
                next_id = int(torch.argmax(logits).item())
            else:
                logits = logits / temperature
                if top_k > 0 and top_k < logits.numel():
                    threshold = torch.topk(logits, top_k).values[-1]
                    logits = logits.masked_fill(logits < threshold, float("-inf"))
                probs = torch.softmax(logits, dim=-1)
                next_id = int(torch.multinomial(probs, num_samples=1, generator=generator).item())
            if next_id in (tokenizer.special("<eos>"), tokenizer.special("<|user|>"), tokenizer.special("<|system|>")):
                break
            generated.append(next_id)
            next_tensor = torch.tensor([[next_id]], dtype=torch.long, device=device)
            x = torch.cat((x, next_tensor), dim=1)[:, -cfg.context:]
    return tokenizer.decode(generated)
