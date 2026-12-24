"""Minimal OpenAI-compatible /v1/chat/completions + /v1/models server for a DRAK LLM checkpoint (stdlib only).
Speaks plain HTTP on the address you give it: put it behind a TLS reverse proxy for the app (the app accepts HTTPS only).
Never forwards to any other model/provider."""
import json, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from .model import generate
from .tokenizer import BPE


def render(messages, tok):
    s = ""
    for m in messages:
        tag = {"user": "<|user|>", "assistant": "<|assistant|>", "system": "<|system|>"}.get(m.get("role"), "<|user|>")
        s += tag + str(m.get("content", "")) + "\n"
    return s + "<|assistant|>"


def make_handler(p, cfg, tok: BPE, model_id="drak-llm", api_token=None):
    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):  # never log request bodies
            pass

        def _send(self, code, obj):
            b = json.dumps(obj).encode()
            self.send_response(code); self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

        def _auth(self):
            if api_token and self.headers.get("Authorization") != f"Bearer {api_token}":
                self._send(401, {"error": {"message": "unauthorized"}}); return False
            return True

        def do_GET(self):
            if not self._auth():
                return
            if self.path.rstrip("/") == "/v1/models":
                self._send(200, {"object": "list", "data": [{"id": model_id, "object": "model", "owned_by": "drak"}]})
            else:
                self._send(404, {"error": {"message": "not found"}})

        def do_POST(self):
            if not self._auth():
                return
            if self.path.rstrip("/") != "/v1/chat/completions":
                return self._send(404, {"error": {"message": "not found"}})
            try:
                n = int(self.headers.get("Content-Length", "0"))
                req = json.loads(self.rfile.read(n))
                msgs = req["messages"]
                assert isinstance(msgs, list) and msgs
            except Exception:
                return self._send(400, {"error": {"message": "invalid request"}})
            ids = tok.encode(render(msgs, tok), bos=True)
            mx = max(1, min(int(req.get("max_tokens", 64)), 256))
            out = generate(p, cfg, ids, mx, temperature=float(req.get("temperature", 0.8)), seed=int(req.get("seed", 0)),
                           stop_id=tok.special("<eos>"))
            text = tok.decode(out[len(ids):])
            self._send(200, {"id": "drak-" + str(int(time.time() * 1000)), "object": "chat.completion", "model": model_id,
                             "choices": [{"index": 0, "message": {"role": "assistant", "content": text}, "finish_reason": "stop"}],
                             "usage": {"prompt_tokens": len(ids), "completion_tokens": len(out) - len(ids)}})
    return H


def serve(p, cfg, tok, host="127.0.0.1", port=8000, **kw):
    s = ThreadingHTTPServer((host, port), make_handler(p, cfg, tok, **kw))
    s.serve_forever()
