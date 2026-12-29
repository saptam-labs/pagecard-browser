# Sightsmith

A desktop agent that watches the screen, marks what it is about to do, and checks that it
actually happened. The model is pluggable: Gemini, any OpenAI-compatible endpoint (Groq,
OpenRouter, LM Studio, llama.cpp, vLLM), or Anthropic. Standard library only, Python 3.9+.

Status: 0.2.0, 29 December 2026. The provider layer, the agent loop, the safety gate, the
privacy path and the change detection are written and tested here. The Windows screen,
input and accessibility code is written and has never run on Windows. The split is kept
visible everywhere below, because it is the difference between a claim and a fact.

Platform order (29 December 2026): Android first, then the browser, then this desktop
layer. The Android plan is in [docs/ANDROID-PLAN.md](docs/ANDROID-PLAN.md); the desktop code
here stays as it is, unrun on Windows, and is last in the order.

## What it is not

- Not a clone of OpenAI Skydive and not built from its binary.
- Not a continuous video stream to a model.
- Not tied to one provider, one key or one billing plan.

## The clone flaws are the specification

The research pass in [docs/skydive-clones-2026-12-29.txt](docs/skydive-clones-2026-12-29.txt)
read the issue trackers of the two clones with real users. Each of their failures has a named
behaviour here that does the opposite, and a test in `tests.py`.

| Flaw in the clones | What Sightsmith does instead | State |
| --- | --- | --- |
| Reports success it did not achieve: "bring Safari to the front" while Finder is in front; "open my Drive folder" opens a website | Every action is followed by a fresh capture and a pixel comparison. No change means the step is reported as `unchanged`, never as done | Tested |
| Clicks a stale coordinate after a replan, or another row's button when a list moves | A step names an element; the name is resolved against the live window at the moment of the action. Raw coordinates are refused unless you allow them | Tested |
| Safety confirmation only understands English, so "Poista", "Slet" and "Ta bort" get pressed without asking | Confirmation words in 19 languages, in code rather than in a prompt | Tested |
| A rate limit inside an HTTP 200 stream becomes "error", with the reason lost | Provider errors are parsed and shown with the provider's own message; 429 and 5xx are retried a bounded number of times, then reported | Tested |
| A long command is silently truncated, then fails to parse | Every action is validated before it runs: unknown type, empty target, oversized text, control characters, out-of-range wait. A bad action is refused with the reason and never half-executed | Tested |
| Repeats the same failing step until the task dies | The same action three times in a row ends the run with an explanation | Tested |
| Unattended runs stall on a confirmation nobody can answer | The confirmation policy fails closed: no terminal, no action | Tested |
| A credential or payment window gets captured and sent | Password managers, the logon and UAC windows and banking or one-time-code titles are refused before capture | Tested |
| Faint on-screen changes missed by the change detector (a light grey stroke counted as "0 changes") | Pixel comparison with a small tolerance and a proportional threshold, plus a region check around the point that was clicked | Tested |
| Windows capture, input and accessibility are unreliable | Written against Win32 and Windows UI Automation; element lookup fails to a refusal, never to a guessed coordinate | Written, not run |

## What runs today

```
python sightsmith.py demo       # the whole loop, mock screen, no key, no network
python sightsmith.py doctor     # what this machine has
python sightsmith.py providers  # the adapters and each one's privacy line
python sightsmith.py config --provider gemini --model MODEL --api-key KEY
python sightsmith.py privacy --allow-screen-send
python sightsmith.py run --text "open notepad and type the date"
```

Local commands, no model, no key, no network, nothing sent:

```
python sightsmith.py do --text "scroll down"
python sightsmith.py do --text "type hello"
python sightsmith.py do --text "press ctrl+s"
python sightsmith.py do --text "click Save"
python sightsmith.py do --text "open notepad"
```

`run` tries that local layer first, so most everyday requests never reach a model.

## Providers

Three adapters ship, and adding another is a small job: see
[docs/PROVIDERS.md](docs/PROVIDERS.md).

| Name | What it talks to | Key |
| --- | --- | --- |
| `gemini` | Google AI Studio / Gemini API | `GEMINI_API_KEY` |
| `openai` | any OpenAI-compatible `/chat/completions`: OpenAI, Groq, OpenRouter, Together, LM Studio, llama.cpp, vLLM | `OPENAI_API_KEY`, or none for a local server |
| `anthropic` | Anthropic Messages API | `ANTHROPIC_API_KEY` |

Choose with `config --provider`, point a local server at `config --base-url`, list what is
configured with `providers`.

Before the first send to a provider, Sightsmith prints one line: what that provider's terms
say about submitted content, and a link to them where there is one. It is printed once per
provider, then never again (`privacy --forget` shows it again). It is a statement, not a
lecture, and Sightsmith does not decide for you which provider to use.

## Privacy

Screen sending is off by default. `do` never sends. When a model step runs, one request
carries one downscaled PNG of the active window, the request text and the step history.
No video, no audio, no continuous stream, nothing written to disk. `--show-payload` prints
the request with the image replaced by its size.

## Budget

A ceiling you set, not the design: 100 model calls a day and 5 a minute by default
(`config --daily-budget`, `config --rpm`). At the ceiling the run stops with a message and
makes no call. It is there so a loop cannot run away, not because of any provider's plan.

## What does not work yet

- **Windows is untested.** `WindowsPlatform` (GDI capture, SendInput, the Esc-twice stop,
  the foreground-window and process check) was written on Linux and has never run on
  Windows. Everything else is covered by the 49 tests.
- **Accessibility lookup is unproven.** Element targets go through Windows UI Automation,
  driven by a PowerShell call. A failure is a refusal, not a guess, which is safe and not
  yet useful.
- **No voice, no on-screen annotations, no OCR, no multi-monitor, no memory between runs.**
- **One action per model call.** Deliberate: it is what keeps verification honest, and it
  costs more calls than a batched planner.
- **Not a browser.** The page-card work in the parent repository is separate.

## Reporting an error

Open an issue with the template in `.github/ISSUE_TEMPLATE/bug_report.md`. It asks for the
platform, the command, what it printed and what it did instead. Errors are expected; this
is where they get fixed.

## Licence

MIT. The repository is public, so the source is readable by anyone whatever the licence
file says.

## Layout

```
sightsmith.py             providers, agent loop, safety, verification, platform layer, CLI
tests.py                  49 tests, mock platform and fake transport, no network
docs/PROVIDERS.md         how to add a provider
docs/ANDROID-PLAN.md      the Android app: APK build, voice, the task loop, the consumer screen
docs/skydive-clones-2026-12-29.txt   the research the flaw table comes from
```
