# Running DRAK's local model on the phone itself (Termux + llama.cpp) — owner steps

Why: the app already speaks to an OpenAI-compatible server and allows plain HTTP to `127.0.0.1`. Running `llama-server` inside Termux on the same phone gives a model that needs no internet, no API key and no vendor — **without adding any LLM code to the Android app**. Nothing below was executed by Claude (no phone, no network); every step must be verified on your device.

**Honest limits.** OPPO A3s = Snapdragon 450 (Cortex-A53), 2 GB RAM. Expect slow generation (unmeasured) and possible out-of-memory kills. Qwen3-0.6B is a tiny model: its Egyptian-Arabic quality and reasoning are unproven and probably weak. If it is too slow or gets killed, the fallback is a private server you own (docs/DRAK_LLM_SERVER.md).

1. Install Termux from F-Droid (you already did for the signing script).
2. `pkg update && pkg install llama-cpp` — if the package is missing, say so: building from source on this phone is heavy and not recommended.
3. Download the exact file documented in docs/DRAK_LLM.md (`Qwen3-0.6B-Q4_K_M.gguf`, pinned URL there) into `~/models/`. Check it: `sha256sum ~/models/Qwen3-0.6B-Q4_K_M.gguf` and compare with the SHA-256 shown on the file's Hugging Face page (the "Files" tab, LFS details). Keep the model on the SD card if internal space is short.
4. Start it with a small context to save RAM:
   `llama-server -m ~/models/Qwen3-0.6B-Q4_K_M.gguf --host 127.0.0.1 --port 8080 -c 1024 -t 4 --alias qwen3-0.6b`
   (`-t 4` = four cores. Add `--api-key <token>` if you want one.)
5. In DRAK AI → Models tab → DRAK LLM: address `http://127.0.0.1:8080`, model name `qwen3-0.6b`, Save, then "اختبار الاتصال". The result now says exactly which stage failed (not configured / server unreachable / key rejected / model name not found / inference failed) and, on success, shows the model's real answer to an Arabic question. A good connection proves only that text came back, not that the model reasons well.
6. Keep Termux alive: acquire its wake lock (`termux-wake-lock`) and exclude Termux from ColorOS battery optimisation, otherwise the server is killed in the background.

Report back: tokens/second (llama-server prints timing), whether Android killed it, and the model's answers to a few Arabic/Egyptian questions. Those are the first real measurements of the device gate described in docs/DRAK_LLM.md.
