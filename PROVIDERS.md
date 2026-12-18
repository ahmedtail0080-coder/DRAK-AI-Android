# Providers

Built-in entries: ChatGPT (OpenAI), Claude (Anthropic), Gemini (Google). Custom: any OpenAI-compatible endpoint (including a local server). Names are editable; none is guaranteed to exist.

- Keys are entered in **Settings** and stored encrypted. A ChatGPT/Claude consumer subscription is not an API key; API use may be billed separately.
- **Models** tab: enable/disable, set model id, test connection (a real request; result and error are stored, secrets redacted), refresh model list, add/remove custom servers.
- Capabilities (tools/images/audio) are declared per kind, not discovered. Custom OpenAI-compatible servers are treated as **text-only** (no tools).
- Defaults: `claude-sonnet-5-5` for Claude (editable); Gemini default id comes from Google's docs and is unverified live.
- Router: "auto" ranks usable providers by needed capability, then preference/cost/speed heuristics (not live prices). Fallback to another provider is off unless enabled in settings.
- Status: verified only against local fake servers. No real vendor call has been made.

Meetings: the provider status shown when choosing participants is honest — "متصل" only if the last test succeeded, "غير مختبر" if a key exists but was never tested, "يحتاج مفتاحًا" without a key, "غير متاح" if disabled or the last test failed. Only enabled providers with a key can join. The price catalog ships empty, so costs are UNKNOWN until the user enters prices.
