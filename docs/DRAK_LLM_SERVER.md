# Running the private DRAK LLM server (owner-side, not run in CI)

The phone only needs an HTTPS address that speaks the OpenAI chat API (`/v1/chat/completions`). Nothing below was executed in this project's CI; it is the intended path and must be verified on your own GPU host.

1. Get a GPU host you control (a PC with an NVIDIA GPU, or a rented GPU VM). Do not use the phone.
2. Serve the chosen model on your own host with an OpenAI-compatible server, e.g. llama.cpp's `llama-server -m <gguf file> --host 127.0.0.1 --port 8000 --api-key <long random token>` (use a llama.cpp build recent enough for the model's architecture; Qwen3.5 needs a recent one), or vLLM for a larger open model on a GPU. Keep the exact GGUF/weights SHA-256 and licence on record. Alternatively `llm/drakllm/serve.py` serves a checkpoint from the research engine (toy fixture only today; never serve it as an assistant). Nothing here has been executed in this project.
3. Put a TLS reverse proxy in front (Caddy/Nginx with a real certificate) so the phone connects over `https://…`. The app refuses plain HTTP to remote hosts.
4. In the app: Models tab → "DRAK LLM": enter the HTTPS address, the model name (`drak-llm`), the token (type it only into the app), Save, then "اختبار الاتصال". The status says "متصل ✓" only after a real round-trip succeeds.
5. Keep the weights and server logs off the phone; user data stays on the phone/SD.

Limits: speed and quality depend on your GPU and the base model; no model has been downloaded, run or evaluated yet (see docs/DRAK_LLM.md); no benchmark against other models has been run.
