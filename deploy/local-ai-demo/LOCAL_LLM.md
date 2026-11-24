# Optional local OpenAI-compatible interview

For the separately opted-in external OpenAI minimum-information mode, see `../../backend/docs/ai/OPENAI_INTERVIEW.md` and `compose.openai.yml`. That mode does not forward the Python LG/survey-grounded prompt. This document continues to describe the original isolated local-provider route, which remains available and is not silently replaced.

For the Python interview process calling an external LLM API (Gemini / OpenAI / public https endpoint) through an allow-listed relay, see `LLM_EGRESS.md` and `compose.llm-egress.yml`. That overlay cannot be combined with this file or with `compose.openai.yml`.

Default compose does not invoke an LLM. An interview request returns UNAVAILABLE/LLM_NOT_CONFIGURED while the prediction completes. Python mock interviews are never published as real generated answers.

For a later local LLM deployment set:

```ini
DEMO_LOCAL_LLM_URL=http://127.0.0.1:8010/v1/chat/completions
DEMO_LOCAL_LLM_MODEL=<your-local-model-name>
```

The URL is the complete chat-completions endpoint required by the unchanged Python v3.2 source. The service must accept messages, model and response_format=json_object. These are runtime settings, not browser VITE variables. No API key or automatic paid fallback is enabled.

Load compose.yml together with compose.local-llm.yml only on the designated test instance. This starts a second Python process on 8001 and points the Backend's optional gateway to it. It does not install an LLM or download model weights. Provision the local LLM separately, sharing the AI container network namespace and listening on loopback 8010. Host Windows localhost is a different namespace and cannot be reached from this isolated configuration. Do not replace the network isolation with an unrestricted bridge or use a cloud URL to work around this.

Core predictions always call the original Python process on 8000 with interview=false. Only explicit interview requests call the second process with interview=true and n_personas=4..24 (default 8). The Backend limits optional work to 30 seconds (the allowed maximum; raised from 20 on 2026-11-24) and reserves time for persistence. A timeout applies to that request only: it does not resend the uncertain request or invalidate the core prediction, and the next request dispatches the interview again (an answer the Python process finished and cached returns at once). Python may still finish in the second process, isolated from the core Python lock. Larger/slow models may require a separately reviewed budget; increasing n adds non-visitor and possibly target panels beyond the requested primary-panel count.

In normal approved REAL Python-sync deployments, keep Manifest and insights approval settings intact, then configure `whatif.ai.interview-base-url` to a distinct loopback Python endpoint. Configuration is rejected for external hosts or the core endpoint. LLM URL/model remain settings of the secondary Python process. The discovery API reports configured status, not proof that the model is healthy or accurate.

When configured but unavailable, Python errors, malformed responses, mock provider, or timeout are represented by an unavailable/withheld interview. No raw provider error or raw persona evidence is returned. Real model-generated content still requires a later integration test. This configuration has only been checked statically; it is not an assertion of successful local LLM execution.

## Optional blockbuster-potential reference grade (v5.1)

`compose.llm-potential.yml` is opt-in and is loaded only on top of `compose.yml` + `compose.llm-egress.yml`. It lets the core prediction process (`ai`) send the plan title (plus the first 200 characters of a description, if any) and the facility name to the configured LLM three times to grade recognition and blockbuster character. No visitor counts or LG data are sent. When the average grade is high, Python adds the check code `BLOCKBUSTER_POTENTIAL` (level INFO); the Backend publishes only the code and level (never the Python message) and the frontend shows a fixed reference sentence. Predicted visitor numbers are unchanged. Without this file the core process stays `mock` and no grade is produced, exactly as before. Validation and limits: `ai/prototype/assets/evidence/potential_v51.json`.
