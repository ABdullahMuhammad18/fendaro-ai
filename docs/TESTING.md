# Testing

## Automated tests (run on every push by GitHub Actions)

`./gradlew testDebugUnitTest` — 44 tests, JVM + Robolectric (Android 14 runtime):

| Suite | Tests | What it proves |
|---|---|---|
| `SchedulerTest` (Robolectric, real Room DB, AlarmManager & notification shadows) | 10 | exact alarm set at the next occurrence · firing posts the notification, records history and reschedules · duplicate alarm delivery ignored · one-time task disables after firing · **missed occurrence while the phone was off is recorded and rescheduled** · **reboot re-arms alarms** · skip next · disabling cancels alarms · heads-up alarm before the task · AI task starts a run · quiet hours post silently |
| `ScheduleParserTest` | 10 | all 7 natural-language commands from the spec + 7 more phrasings, problems and non-commands |
| `RecurrenceTest` | 11 | day 31 → 28/30, 29 Feb birthdays, start/end dates, past one-offs, intervals, weekly wrap, skip-next, DST wall clock, quiet hours across midnight, descriptions, JSON round-trip |
| `MemoryCommandsTest` | 6 | spec memory commands, non-commands, birthday parsing, sensitive detection, age from DOB, stated age ageing on birthdays |
| `FileFormatsTest` | 6 | slide parsing from model output, PPTX well-formed + complete (all parts parse as XML, notes present), DOCX and XLSX round-trips, missing data stays missing, aggregation + factual explanation |
| `ScreenshotTest` | 1 | renders 12 real screens (11 screens + scrolled chart) with seeded data to PNG (see below) |

Results for each build are attached to the `debug-latest` GitHub release as `test-report.zip`.

### Scheduled-task testing results

All 10 `SchedulerTest` cases pass, plus the 21 schedule-maths and parser tests. Example cases with the
clock at Tue 15 Dec 2026 12:08 (Asia/Karachi):

| Command / case | Result |
|---|---|
| "Remind me to study every day at 7:30 PM." | Daily 19:30 → next today 19:30 |
| "Remind me about my birthday one week before." (birthday 16 July) | Yearly 9 Jul 09:00 → next 9 Jul 2027 |
| "Ask me five maths questions every evening." | AI task, daily 19:00 |
| "Prepare my weekly study plan every Sunday." | AI task, weekly Sun 09:00 → next Sun 20 Dec |
| "Remind me to walk for 30 minutes every morning." | Daily 07:00 (or wake-up + 15 min) → next tomorrow |
| "Review my goals every Friday." | AI task, weekly Fri |
| "Remind me to sleep at 11 PM." | Once, today 23:00 |
| Phone off at the due time, then boot | "Missed" in history + notification; next occurrence armed |
| Reboot with an upcoming task | Alarm re-armed, no false "missed" |
| Same alarm delivered twice | Handled once |

## Native engine tests (llama.cpp JNI bridge)

`app/src/main/cpp/fendaro_llama.cpp` was compiled for x86-64 against the same pinned llama.cpp commit and
driven from Java with a tiny random-weight Qwen2 GGUF (real Qwen2 tokenizer + chat template).
18/18 checks passed: load, model info, Jinja chat template, token counting, streaming generation,
**KV-cache prefix reuse on the next turn**, stop via callback, stop from another thread, prompt-too-long
error, UTF-8 chunk boundaries never splitting characters (Urdu/emoji), unload, error codes.
On GitHub Actions the same code is cross-compiled for arm64-v8a with CPU variants armv8.0 → armv9.2.

## File generators

Generated PPTX files (4 designs + an Urdu RTL deck) open in python-pptx (slides, text, speaker notes) and
convert cleanly with LibreOffice; DOCX opens in python-docx with correct heading/list styles; XLSX opens in
openpyxl with numeric cells as numbers.

## Code companion

`companion/fendaro_companion.py` tested: health endpoint, token auth (401 on wrong token), Python run with
stdout/stderr/exit code, 2-second timeout kill, refusal to run when Docker is unavailable.

## Screenshots

`ScreenshotTest` renders the actual Compose screens on the JVM (Robolectric native graphics, Galaxy A56
size 411×891 dp, dark theme) and saves them to `app/build/screenshots`; CI publishes them as
`screenshots.zip` on the release. They are real renders of the app code, not mockups — but they are not
photographs of a phone, and system bars are not shown.

## Not covered automatically — please test on the phone

I couldn't run the APK on a physical Galaxy A56 from the build environment. Checklist for the first install:

1. Onboarding → finish; notification permission prompt appears.
2. Settings → Models → download Qwen2.5 1.5B; chat in airplane mode; check the "On-device · tok/s" label.
3. Long answer → Stop; Regenerate; Edit & resend; read aloud; copy; export chat to PDF.
4. "Remind me to drink water in 2 minutes" → Create → lock the phone → notification arrives; tap Done.
5. Settings → Reminders → test reminder; restart the phone with a reminder due in 3 minutes.
6. Attach a PDF → "Summarise"; attach a screenshot → ask about it (OCR).
7. Create → Presentation → export PPTX → open in PowerPoint / Google Slides.
8. Create → Chart → paste data → export PNG/XLSX.
9. Memory: "Remember that my birthday is 16 July" → "What do you remember about me?" → "Forget my birthday".
10. Optional: connect Ollama on the laptop (docs/CONNECT.md) and pick it in the model selector.
