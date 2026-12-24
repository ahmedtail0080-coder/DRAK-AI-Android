"""DRAK LLM reference implementation: decoder-only Transformer, byte-level BPE, data pipeline, trainer, quantizer, server.
Pure Python + NumPy. Written for the DRAK AI project; no pretrained weights, no third-party model code, no network calls.
This code is an engine. Weights produced by the tests are tiny fixtures and are NOT a usable language model."""
__version__ = "0.1.0"
