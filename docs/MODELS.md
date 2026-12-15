# Models

## Recommended (built into Settings → Models)

| Model | Role | Size | Notes |
|---|---|---|---|
| Qwen2.5 0.5B Instruct Q4_K_M | Fast | 491 MB | Very fast, simple tasks |
| **Qwen2.5 1.5B Instruct Q4_K_M** | General | 1.12 GB | Best first download |
| Llama 3.2 3B Instruct Q4_K_M | General | 2.02 GB | Better writing, ~half the speed |
| Qwen2.5 Coder 1.5B Instruct Q4_K_M | Coding | 1.12 GB | Code and debugging |
| Qwen3 1.7B Q8_0 | Reasoning | 1.83 GB | Thinks before answering |
| Qwen3 4B Q4_K_M | Reasoning | 2.50 GB | Strongest; best on 12 GB RAM |

Sizes and URLs were verified against Hugging Face. Downloads resume after interruptions, check free space
first, and verify the GGUF header before the model is marked ready.

## How models are chosen

1. The model you pick in the chat's model selector (per chat), otherwise
2. with **Pick model by mode** on: the model assigned to the mode's role (Coding → Coding,
   Teacher/Study → Reasoning, Custom → Custom, others → General), otherwise
3. the **Default model**, otherwise
4. any downloaded model (General first), otherwise any enabled laptop/VPS connection.

Images: if the chat has an image and a **vision** model is configured on a connection, it is used;
otherwise the image is OCR'd on the phone and the text is given to the model (the answer says so).

## Generation settings (Settings → Models)

- **Context length** 4096 by default. 8192 works on 12 GB with ≤ 4B models but the first answer in a long
  chat takes longer. If a chat outgrows the context, the oldest messages are dropped automatically
  (system prompt and latest message are always kept).
- **Max answer length** 1024 tokens by default.
- **Threads** 4 (the A56's performance cores). Try 6 for prompt-heavy work (documents).
- **Unload after idle** 5 minutes — frees ~1–3 GB RAM; reloading takes a few seconds.

## Adding new models

Any **GGUF chat model** supported by llama.cpp works (Llama, Qwen, Gemma, Mistral, Phi, DeepSeek, SmolLM,
Granite…). Prefer `Q4_K_M` (or `Q4_0`, which is fastest on ARM) and 0.5–4B parameters.

- **From a URL**: Settings → Models → *Add GGUF from URL*. Use the direct file link, e.g.
  `https://huggingface.co/<org>/<repo>/resolve/main/<file>.gguf`. Pick a role and tick *Reasoning* for
  thinking models.
- **From a file**: copy the `.gguf` to the phone (USB/Drive) → *Import .gguf file*.
- **To the catalog (code)**: add a `CatalogModel(...)` entry in
  `app/src/main/java/online/fendaro/ai/llm/ModelManager.kt` (id, name, role, size in bytes, URL, file name,
  description, recommended context, thinking flag).

The chat template is read from the GGUF metadata and applied with llama.cpp's Jinja engine, so models with
their own template need no extra configuration.

## Custom / unrestricted-style local model

Set a model's role to **Custom** (or assign one in *Which model answers → Custom*) and write your own system
prompt in Settings → Response modes → Custom. The app adds no refusal layer of its own; what the model will
do depends on the model you load.
