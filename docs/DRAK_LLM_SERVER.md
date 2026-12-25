# Running the private DRAK LLM server (owner-side, not run in CI)

The phone only needs an HTTPS address that speaks the OpenAI chat API (`/v1/chat/completions`). Nothing below was executed in this project's CI; it is the intended path and must be verified on your own GPU host.

1. Get a GPU host you control (a PC with an NVIDIA GPU, or a rented GPU VM). Do not use the phone.
2. Serve DRAK's own checkpoint with the stdlib server in this repo (plain HTTP on the host; the TLS proxy in step 3 provides HTTPS):
   `cd llm && python3 -c "from drakllm.model import load_checkpoint; from drakllm.tokenizer import BPE; from drakllm.serve import serve; p,c,_=load_checkpoint('final.npz'); serve(p,c,BPE.load('tokenizer.json'),api_token='<long random token>')"`
   Only a trained, evaluated DRAK checkpoint belongs here. Today only a toy fixture exists, which must not be served as an assistant. (The endpoint is OpenAI-compatible, so any server you operate for DRAK's own weights works too; do not point it at third-party company models if you want DRAK to be independent.)
3. Put a TLS reverse proxy in front (Caddy/Nginx with a real certificate) so the phone connects over `https://…`. The app refuses plain HTTP to remote hosts.
4. In the app: Models tab → "DRAK LLM": enter the HTTPS address, the model name (`drak-llm`), the token (type it only into the app), Save, then "اختبار الاتصال". The status says "متصل ✓" only after a real round-trip succeeds.
5. Keep the weights and server logs off the phone; user data stays on the phone/SD.

Limits: speed and quality depend on your GPU and the base model; no real DRAK weights exist yet (see docs/DRAK_LLM_TRAINING.md); no benchmark against other models has been run.
