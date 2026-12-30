# Egyptian Tiny-Voca ONNX asset verifier

This developer-side helper acquires the **pinned** Egyptian model artifact and checks its SHA-256 before making the destination visible. It does not place weights in the Android APK and does not execute synthesis.

## Download and verify

From the repository root:

    python3 tools/egyptian_tts/verify_model_asset.py

The default output is ignored by Git:

    build/egyptian-tts/tiny-voca-neural-egyptian-fp32.onnx

Choose another location with --output PATH. The tool uses the immutable upstream revision in verify_model_asset.py, streams in bounded chunks, enforces a 40 MiB ceiling, checks the pinned SHA-256, and uses an atomic replacement only after successful verification. A failed or interrupted download leaves an existing destination untouched and removes its temporary .part file.

## Verify an existing file

    python3 tools/egyptian_tts/verify_model_asset.py \
      --verify-existing build/egyptian-tts/tiny-voca-neural-egyptian-fp32.onnx

## Inspect the ONNX graph metadata (optional)

Install Python ONNX Runtime, then add --inspect-onnx to either command:

    python3 -m pip install onnxruntime
    python3 tools/egyptian_tts/verify_model_asset.py \
      --verify-existing build/egyptian-tts/tiny-voca-neural-egyptian-fp32.onnx \
      --inspect-onnx

Inspection checks the expected input/output names, tensor types and ranks. It opens the graph but deliberately does **not** run inference or synthesize audio.

## Important boundary

The file is a phoneme/stress-to-waveform graph, not a raw-text TTS frontend. Egyptian and English text-to-phoneme parity against the pinned Python implementation is still required before adding ONNX Runtime to the Android app. Do not treat successful asset verification as working Egyptian speech.
