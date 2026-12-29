# Desk

A small desktop agent for Windows that runs on a free Google AI Studio key.

You type what you want done. Desk looks at the active window, asks a Gemini model for
one step, does that step, and then checks the screen before it tells you anything
happened.

Status: first working version, 29 December 2026. The loop, the safety gate, the quota
guard and the local command layer are written and tested. The Windows screen, input and
accessibility code is written but has not been run on Windows yet. See "What does not
work yet" below, which is the honest list, not a marketing one.

## What it is not

- Not a clone of OpenAI Skydive and not built from its binary. Skydive is a feature
  inside the ChatGPT desktop app, needs ChatGPT Pro at $100 a month, and exposes nothing
  to other software. Desk is the opposite: one script you run yourself.
- Not a continuous video stream to a model. The free tier cannot carry that, and a
  screen stream is the worst possible thing to send to unpaid quota.
- Not a paid product, not a subscription, and it does not bundle a model.

## What it does differently from the clones that already exist

The research pass in `docs/skydive-clones-2026-12-29.txt` read the issue trackers of the
two clones with real users. Their failures are not about speed, and Desk is built around
those three:

1. **It does not claim what it did not see.** Every action is followed by a fresh capture
   and a comparison. If the pixels did not change, the step is reported as `unchanged`,
   not as done. A model saying "done" is not evidence.
2. **It acts on an element, not on a coordinate.** A step names the control ("Save",
   "Export"), and the name is resolved against the live window at the moment of the
   action. A replan cannot reuse a stale coordinate, because no coordinate is stored.
   Raw coordinates are refused unless you turn them on deliberately.
3. **Safety is in code, in more than one language.** The blocklist and the confirmation
   words cover English, German, French, Spanish, Italian, Portuguese, Dutch, Polish,
   Czech, Finnish, Swedish, Danish, Norwegian, Chinese, Japanese, Korean, Russian, Greek
   and Hindi. "Poista", "Slet" and "Ta bort" are exactly the words that both big clones
   let through.

## Requirements

- Windows 10 (build 19041) or Windows 11
- Python 3.9 or newer. Standard library only, nothing to pip install
- A free Gemini API key from https://aistudio.google.com/apikey, only if you want model
  steps. Local commands need no key at all

## Quick start

```
python desk.py demo          # the whole loop, on a mock screen, no key, no network
python desk.py doctor        # what this machine has, and what is missing
python desk.py config --api-key YOUR_KEY
python desk.py models        # list what the key can use, then:
python desk.py config --model MODEL_NAME
python desk.py privacy --allow-screen-send
python desk.py run --text "open notepad and type the date"
```

Commands that need no model, no key and no network, and never send anything:

```
python desk.py do --text "scroll down"
python desk.py do --text "type hello"
python desk.py do --text "press ctrl+s"
python desk.py do --text "click Save"
python desk.py do --text "open notepad"
```

`run` tries that local layer first. Only a request that the local layer cannot express
reaches a model.

## Privacy: what leaves the machine

Default: nothing. `privacy` starts with screen sending off, and `do` never sends.

When you allow it, one request contains:

- one downscaled PNG of the active window (half size, whole window, not the whole desktop)
- your request text
- the list of steps already taken in this task

It goes to `generativelanguage.googleapis.com`. There is no video, no audio, no
continuous stream, and no file written to disk. `--show-payload` prints the exact request
before it is sent, with the image replaced by its size.

Refused before capture: windows belonging to password managers and credential UIs
(1Password, Bitwarden, KeePass, Dashlane, NordPass, Proton Pass, LastPass, the Windows
logon and UAC windows), and titles that look like banking, payment or one-time-code
screens. Those never leave the machine, whatever else is configured.

### The free tier clause you should read once

Google's terms for unpaid quota (AI Studio and the free Gemini API tier) say Google uses
what you submit to improve its products and machine learning, that human reviewers may
read it, and that you should not submit sensitive, confidential or personal
information. A screenshot of your desktop is exactly that. A billed key does not carry
that clause.

Desk makes you see this once, before the first model call, and records that you did
(`privacy --paid-tier` skips it if your key is billed). It cannot detect which kind of
key you have, so it asks rather than guesses.

## The free tier as a design constraint

Desk caps itself at 100 model calls a day and 5 a minute. Both are configurable:

```
python desk.py config --daily-cap 40 --rpm 3
```

When the cap is reached, the run stops with a message that says so, and no call is made.
When Google answers 429, the message carries the retry delay if Google sent one, and the
run stops rather than retrying in a loop. Nothing here spreads load across several keys
or accounts to get around a quota. That is a terms problem, not a technical one.

For reference, Google's published free limits for the Live models are 5 requests a
minute, 20 a day and 5 concurrent sessions (gemini-live-1), and 1 session and 5 requests
a day for gemini-live-duplex-1. Desk does not use Live, because a desktop agent that
streams video is not something a free key can carry.

## What does not work yet

Being specific, because this list is the useful part:

- **Windows is untested here.** Every line of `WindowsPlatform` (GDI capture, SendInput,
  the Esc-twice stop, the foreground-window check) was written on Linux and has not been
  run on a Windows machine. The loop, grammar, safety, quota and verification are
  exercised by 29 tests against a mock platform.
- **Accessibility lookup is unproven.** Element targets are resolved through Windows UI
  Automation, driven by a PowerShell call. If it fails, the step is refused rather than
  clicked at a guessed spot, which is safe but not useful. A native UI Automation
  binding would be better and is not written.
- **No voice.** Typed text only.
- **No on-screen annotations.** Skydive can circle a button and teach you; Desk cannot
  draw anything yet.
- **No multi-monitor or per-app window selection.** It captures the foreground window.
- **No OCR and no page-card.** The model reads the pixels; nothing reads the text.
- **No memory between tasks.** Each run starts from the screen.
- **One action per model call.** That is deliberate (it is what keeps verification
  honest), but it costs more calls than a batched planner would.

## Licence

MIT. The repository is public, so the source is readable by anyone whatever the licence
file says; the licence is honest about that rather than pretending otherwise.

## Layout

```
desk/desk.py     the whole agent: platform layer, grammar, safety, quota, Gemini client, loop, CLI
desk/tests.py    29 tests, run anywhere, mock platform, no network
```
