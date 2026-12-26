# Running DRAK's local model on the phone itself (Termux + llama.cpp) — owner steps

Why: the app already speaks to an OpenAI-compatible server and allows plain HTTP to `127.0.0.1`. Running `llama-server` inside Termux on the same phone gives a model that needs no internet, no API key and no vendor — **without adding any LLM code to the Android app**. Nothing below was executed by Claude (no phone, no network); every step must be verified on your device.

**Honest limits.** OPPO A3s = Snapdragon 450 (Cortex-A53), 2 GB RAM. Expect slow generation (unmeasured) and possible out-of-memory kills. Qwen3-0.6B is a tiny model: its Egyptian-Arabic quality and reasoning are unproven and probably weak. If it is too slow or gets killed, the fallback is a private server you own (docs/DRAK_LLM_SERVER.md).

1. Install Termux from F-Droid (you already did for the signing script).
2. Install the packaged runtime (do not compile it from source on this 2 GB phone):
   `pkg update && pkg upgrade -y && pkg install llama-cpp curl`
   Verify the server exists: `command -v llama-server && llama-server --version`. The Termux main repository currently provides `llama-cpp`; if installation fails, copy the exact package error rather than trying a large source build. ([Termux llama-cpp package](https://github.com/termux/termux-packages/tree/master/packages/llama-cpp))
3. **Check SD-card access before downloading the 397 MB model.** Run `termux-setup-storage` and grant Termux Storage permission when Android asks. Then run:
   ```sh
   ls -la "$HOME/storage"
   if [ -d "$HOME/storage/external-1" ] && [ -w "$HOME/storage/external-1" ]; then
     MODEL_DIR="$HOME/storage/external-1/DRAK/models"
   else
     MODEL_DIR="$HOME/models"
   fi
   mkdir -p "$MODEL_DIR"
   printf 'Model directory: %s\n' "$MODEL_DIR"
   printf '%s\n' "$MODEL_DIR" > "$HOME/.drak-model-dir"
   df -h "$MODEL_DIR"
   ```
   On Termux, `~/storage/external-1`—when the device exposes it—is Termux's private app directory on the external SD card, not the SD-card root. If it is absent or not writable, do not assume the card is accessible; use `~/models` only after checking free space. ([Termux storage documentation](https://github.com/termux/termux-tools/blob/master/doc/termux.1.md.in); [external-storage issue](https://github.com/termux/termux-app/issues/4439))
4. Download the exact file documented in docs/DRAK_LLM.md (`Qwen3-0.6B-Q4_K_M.gguf`, pinned URL there) into the directory selected above. The saved path is in `$HOME/.drak-model-dir`. Check it:
   ```sh
   MODEL_DIR="$(cat "$HOME/.drak-model-dir")"
   sha256sum "$MODEL_DIR/Qwen3-0.6B-Q4_K_M.gguf"
   ```
   Compare the SHA-256 with the pinned value in docs/DRAK_LLM.md. Keep the executable `llama-server` in Termux's package path; use the SD card for the model data file only.
5. Start the server (the model path is read from the saved location):
   ```sh
   MODEL_DIR="$(cat "$HOME/.drak-model-dir")"
   llama-server -m "$MODEL_DIR/Qwen3-0.6B-Q4_K_M.gguf" --host 127.0.0.1 --port 8080 -c 1024 -t 4 --alias qwen3-0.6b
   ```
   (`-t 4` = four CPU threads. Add `--api-key <token>` only if you also configure the same token in the app.)
6. In DRAK AI → Models tab → DRAK LLM: address `http://127.0.0.1:8080`, model name `qwen3-0.6b`, Save, then "اختبار الاتصال". The result now says exactly which stage failed (not configured / server unreachable / key rejected / model name not found / inference failed) and, on success, shows the model's real answer to an Arabic question. A good connection proves only that text came back, not that the model reasons well.
7. Keep Termux alive: acquire its wake lock (`termux-wake-lock`) and exclude Termux from ColorOS battery optimisation, otherwise the server is killed in the background.

Report back: tokens/second (llama-server prints timing), whether Android killed it, and the model's answers to a few Arabic/Egyptian questions. Those are the first real measurements of the device gate described in docs/DRAK_LLM.md.
