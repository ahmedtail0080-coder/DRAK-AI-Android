# Running the private DRAK LLM server (owner-side, not run in CI)

The phone only needs an HTTPS address that speaks the OpenAI chat API (`/v1/chat/completions`). The instructions below describe an owner-controlled deployment path; they have not been completed end-to-end against an accepted DRAK checkpoint. Research-only Arabic training runs now exist, but no checkpoint has passed the capability gate.

1. Get a GPU host you control (a PC with an NVIDIA GPU, or a rented GPU VM). Do not use the phone.
2. Serve the chosen model on your own host with an OpenAI-compatible server, e.g. llama.cpp's `llama-server -m <gguf file> --host 127.0.0.1 --port 8000 --api-key <long random token>` (use a llama.cpp build recent enough for the model's architecture; Qwen3.5 needs a recent one), or vLLM for a larger open model on a GPU. Keep the exact GGUF/weights SHA-256 and licence on record. Alternatively `llm/drakllm/serve.py` serves a checkpoint from the research engine (toy fixture only today; never serve it as an assistant). Nothing here has been executed in this project.
3. Put a TLS reverse proxy in front (Caddy/Nginx with a real certificate) so the phone connects over `https://…`. The app refuses plain HTTP to remote hosts.
4. In the app: Models tab → "DRAK LLM": enter the HTTPS address, the model name (`drak-llm`), the token (type it only into the app), Save, then "اختبار الاتصال". The status says "متصل ✓" only after a real round-trip succeeds.
5. Keep the weights and server logs off the phone; user data stays on the phone/SD.

Limits: two from-scratch Arabic research runs have completed, but both produced incoherent outputs and are not production candidates. A larger 30,000-step CPU run is in progress in a separate review branch. No accepted DRAK checkpoint has been connected to Android, no live inference server has been tested, and no benchmark against an accepted production model has been run. See `docs/DRAK_LLM.md` for run IDs, metrics and remaining gates.
