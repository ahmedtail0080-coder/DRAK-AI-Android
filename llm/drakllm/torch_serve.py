"""Private OpenAI-compatible server for a trained DRAK PyTorch checkpoint.

Bind to loopback by default. For a remote phone connection, put this behind an
owner-managed HTTPS reverse proxy or private VPN. A bearer token is mandatory.
Request bodies are never logged and no commercial provider fallback exists.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import secrets
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from .torch_engine import generate, load_model
from .tokenizer import escape_control_tokens


def render(messages) -> str:
    rendered = []
    for row in messages:
        if not isinstance(row, dict):
            raise ValueError("each message must be an object")
        role = row.get("role")
        if role not in ("system", "user", "assistant"):
            raise ValueError("unsupported message role")
        content = row.get("content")
        if not isinstance(content, str):
            raise ValueError("message content must be text")
        tag = {"system": "<|system|>", "user": "<|user|>", "assistant": "<|assistant|>"}[role]
        rendered.append(tag + escape_control_tokens(content) + "\n")
    if not rendered or not any(row.get("role") == "user" for row in messages):
        raise ValueError("at least one user message is required")
    return "".join(rendered) + "<|assistant|>"


def make_handler(model, cfg, tokenizer, api_token: str, device_name: str, inference_slots, weights_sha256: str = "", tokenizer_sha256: str = ""):
    class Handler(BaseHTTPRequestHandler):
        server_version = "DRAK-LLM"
        sys_version = ""

        def log_message(self, *_args):
            # Never log remote addresses, request bodies, prompts, or generated text.
            return

        def _send(self, status: int, payload: dict):
            raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(raw)

        def _authorized(self) -> bool:
            supplied = self.headers.get("Authorization", "")
            expected = "Bearer " + api_token
            if not secrets.compare_digest(supplied, expected):
                self._send(401, {"error": {"message": "unauthorized"}})
                return False
            return True

        def do_GET(self):
            if not self._authorized():
                return
            if self.path.rstrip("/") == "/v1/models":
                self._send(200, {
                    "object": "list",
                    "data": [{"id": "drak-llm", "object": "model", "owned_by": "drak"}],
                })
            elif self.path.rstrip("/") == "/drak/status":
                self._send(200, {
                    "model_id": "drak-llm",
                    "format": "drak-llm-pytorch",
                    "weights_sha256": weights_sha256,
                    "tokenizer_sha256": tokenizer_sha256,
                    "weights_origin": "random-init",
                    "pretrained_weights_used": False,
                    "third_party_model_outputs_used": False,
                })
            elif self.path.rstrip("/") == "/health":
                self._send(200, {"status": "ok", "model": "drak-llm"})
            else:
                self._send(404, {"error": {"message": "not found"}})

        def do_POST(self):
            if not self._authorized():
                return
            if self.path.rstrip("/") != "/v1/chat/completions":
                self._send(404, {"error": {"message": "not found"}})
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if length <= 0 or length > 1_048_576:
                    raise ValueError("request body exceeds 1 MiB limit")
                req = json.loads(self.rfile.read(length))
                if not isinstance(req, dict):
                    raise ValueError("request must be a JSON object")
                messages = req.get("messages")
                if not isinstance(messages, list) or not messages or len(messages) > 64:
                    raise ValueError("messages must be a non-empty list of at most 64 items")
                prompt = render(messages)
                max_tokens = max(1, min(int(req.get("max_tokens", 128)), 512))
                temperature = float(req.get("temperature", 0.7))
                if not 0 <= temperature <= 2:
                    raise ValueError("temperature must be between 0 and 2")
                top_k = max(0, min(int(req.get("top_k", 40)), 200))
                seed = int(req.get("seed", 0))
            except Exception as exc:
                self._send(400, {"error": {"message": str(exc)[:160]}})
                return

            if not inference_slots.acquire(blocking=False):
                self._send(429, {"error": {"message": "DRAK inference queue is busy; retry later"}})
                return
            try:
                prompt_ids = tokenizer.encode(prompt, bos=True)
                generated_text = generate(
                    model, cfg, tokenizer, prompt,
                    max_new_tokens=max_tokens,
                    temperature=temperature,
                    top_k=top_k,
                    device_name=device_name,
                    seed=seed,
                )
                completion_ids = tokenizer.encode(generated_text)
                self._send(200, {
                    "id": "drak-" + str(int(time.time() * 1000)),
                    "object": "chat.completion",
                    "model": "drak-llm",
                    "choices": [{
                        "index": 0,
                        "message": {"role": "assistant", "content": generated_text},
                        "finish_reason": "stop",
                    }],
                    "usage": {
                        "prompt_tokens": len(prompt_ids),
                        "completion_tokens": len(completion_ids),
                        "total_tokens": len(prompt_ids) + len(completion_ids),
                    },
                })
            except Exception as exc:
                # Never log prompts, outputs, keys, file paths, or exception messages.
                print("DRAK inference failed: " + type(exc).__name__, file=sys.stderr, flush=True)
                self._send(500, {"error": {"message": "DRAK inference failed; the private server logged only the exception type"}})
            finally:
                inference_slots.release()

    return Handler


def serve(checkpoint: str, tokenizer_path: str, host="127.0.0.1", port=8000,
          device="cuda", api_token=None):
    if not api_token or len(api_token) < 24:
        raise ValueError("DRAK_LLM_API_TOKEN must be set to a random secret of at least 24 characters")
    if host not in ("127.0.0.1", "localhost", "::1") and not os.environ.get("DRAK_LLM_TLS_TERMINATED"):
        raise ValueError("non-loopback binding requires a TLS reverse proxy; set DRAK_LLM_TLS_TERMINATED=1 only behind your own verified TLS proxy")
    model, cfg, tok = load_model(checkpoint, tokenizer_path, device_name=device)
    def sha256_file(path: str) -> str:
        digest = hashlib.sha256()
        with Path(path).open("rb") as source:
            for chunk in iter(lambda: source.read(1024 * 1024), b""):
                digest.update(chunk)
        return digest.hexdigest()
    weights_sha256 = sha256_file(checkpoint)
    tokenizer_sha256 = sha256_file(tokenizer_path)
    # One generation at a time: avoids unbounded concurrent GPU allocations on a private host.
    inference_slots = threading.BoundedSemaphore(1)
    server = ThreadingHTTPServer((host, port), make_handler(model, cfg, tok, api_token, device, inference_slots, weights_sha256, tokenizer_sha256))
    try:
        server.serve_forever()
    finally:
        server.server_close()


def main(argv=None):
    parser = argparse.ArgumentParser(description="Run the private DRAK LLM server.")
    parser.add_argument("--checkpoint", required=True)
    parser.add_argument("--tokenizer", required=True)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8000)
    parser.add_argument("--device", default="cuda")
    parser.add_argument("--token-env", default="DRAK_LLM_API_TOKEN")
    args = parser.parse_args(argv)
    serve(
        args.checkpoint,
        args.tokenizer,
        host=args.host,
        port=args.port,
        device=args.device,
        api_token=os.environ.get(args.token_env),
    )


if __name__ == "__main__":
    main()
