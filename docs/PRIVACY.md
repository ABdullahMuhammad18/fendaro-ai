# Memory & privacy

## What is stored, and where

| Data | Where | Protection |
|---|---|---|
| Profile (onboarding answers) | DataStore on the phone | AES-256-GCM, key in Android Keystore (hardware-backed, non-exportable) |
| Memories | Room database on the phone | Each value AES-256-GCM encrypted with the same key |
| API keys, companion tokens | DataStore | Encrypted; never in backups |
| Chats, documents, images, tasks, creations | App-private storage | Android sandbox; excluded from Google cloud backup and device transfer |
| Models | App-private storage | Downloaded once from Hugging Face |
| Backups | Where you save them | Optional password encryption (PBKDF2-SHA256 120k + AES-256-GCM) |

No account, analytics, ads, crash reporting or background network calls. Network is used only for: model
downloads you start, and chats/tasks that you point at a laptop/VPS/API connection.

## How memory works

- **Nothing is saved silently.** Memory is written only from onboarding, explicit commands ("Remember that …"),
  or the Memory tab. Normal conversation is never mined for facts.
- **Temporary vs permanent**: the chat history is temporary context for that chat; memory is permanent and
  shared across chats.
- **Sensitive facts** (health, finances, passwords/secrets, ID numbers, religion/politics, sexuality, exact
  address/phone) need an explicit *Save* confirmation and are marked sensitive.
- **Use**: when memory and personalisation are on, a short profile + saved facts are added to the model's
  instructions with the rule to use them only when relevant and never invent details.
- **Private chats**: "Do not remember this conversation" (or the ⋮ menu) turns off memory use and saving for
  that chat. Personal memory is never sent with it.
- **Remote models**: if you chat with a laptop/VPS/API model while memory is on, that personal context is sent
  to that server as part of the prompt — the answer is labelled with where it ran. Turn personalisation off or
  use a private chat to avoid this. Scheduled AI tasks that use an online model must be explicitly allowed.
- **Age** is calculated from the date of birth, so it is always current ("Update my age" shows it).

## Your controls

Memory tab: memory on/off, personalisation on/off, use habits for scheduled tasks on/off, view / edit /
delete each memory, add memories, export (JSON, plain text — keep it safe), import, delete all.
Settings → Privacy: backup/restore, delete all chats / memory / tasks / everything, permission status.

Chat commands handled on the phone (never sent to a model): *Remember that…*, *Forget…*, *What do you
remember about me?*, *Do not remember this conversation*, *You can remember this conversation*,
*Update my age*, *My age is 19*, *Stop/Start using my habits for reminders*, *Turn off/on memory*.
