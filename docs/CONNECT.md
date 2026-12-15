# Connecting a laptop or VPS

Normal chat keeps working offline on the phone. A connection is only used when you select it (model
selector, role assignment, or default), and each answer is labelled *Local computer*, *VPS* or *External API*.

## Ollama on your laptop (Windows/macOS/Linux)

```bash
# 1. Install Ollama from https://ollama.com and pull a model
ollama pull qwen2.5:7b          # chat
ollama pull qwen2.5vl:7b        # optional vision model for screenshots/images

# 2. Let the phone reach it (listen on all interfaces)
#    Windows (PowerShell, then restart Ollama):
setx OLLAMA_HOST 0.0.0.0
#    Linux (systemd): sudo systemctl edit ollama  →  Environment="OLLAMA_HOST=0.0.0.0"
```

In the app: Settings → Laptop, VPS & APIs → Add connection → **Ollama**, *My computer*,
Base URL `http://<laptop-ip>:11434` → *Test & list models* → choose the chat and vision models → Save.

## From anywhere: Tailscale (recommended)

Install Tailscale on the phone and the laptop/VPS and sign in to the same account. Use the machine's
`100.x.y.z` Tailscale address as the Base URL. Traffic is end-to-end encrypted and the port is not exposed to
the internet. (Firewalls: allow TCP 11434 / 8080 / 8787 on the Tailscale interface only.)

## VPS

Same as above with *My VPS* selected. Never expose Ollama (it has no authentication) directly on a public IP —
use Tailscale, an SSH tunnel, or a reverse proxy with a token. For an OpenAI-compatible server with an API key
(e.g. `llama-server --api-key …`) choose **OpenAI-compatible** and enter the key; it is stored encrypted.

```bash
# llama.cpp server on a VPS (OpenAI-compatible, with a key)
llama-server -m qwen2.5-7b-instruct-q4_k_m.gguf --host 0.0.0.0 --port 8080 --api-key CHANGE_ME -c 8192
```

## External APIs

Any OpenAI-compatible API works (OpenRouter, OpenAI, Groq, Together…): Base URL e.g.
`https://openrouter.ai/api/v1`, your key, a model name. These are labelled *External API*; your messages and
(if memory is on) your personal context are sent to that provider.

## Code companion (run Python/JS/Bash from the Code workspace)

```bash
python3 companion/fendaro_companion.py --token LONG_RANDOM_SECRET     # port 8787
```

Requires Docker: each run uses a fresh container with **no network**, 256 MB RAM, 1 CPU, read-only root FS
and a time limit. Without Docker it refuses to run code (unless you start it with `--allow-unsandboxed`).
In the app, edit the connection → Companion URL `http://<ip>:8787` + the same token. Code is sent only when you
tap **Run** and confirm.
