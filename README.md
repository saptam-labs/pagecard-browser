# saptam-labs

Small, free tools that let an agent work on a real device without a paid key, and the research
behind them. One folder per project; each folder's README says what it is, its status, and how
to run it.

| Project | What it is | Status |
| --- | --- | --- |
| [browser/](browser/) | An AI-first browser for PC and Android that works from existing sign-ins with no API keys: page-card protocol, encrypted local vault, pacing layer, on Chromium | Design stage, documents only |
| [sightsmith/](sightsmith/) | An agent with a pluggable model, a check after every action, and the failures of the existing Skydive clones as its specification. Android app and desktop | 0.2.0. Providers, loop, safety and verification tested; the Android app builds and its unit tests pass in CI, but it has not been run on a phone yet; the Windows layer is written, not run |
| [skills/](skills/) | An agent-skill format and toolkit, with the research on how the existing ones are built and where they break | Research written (README and proposal), nothing built |

## Install in one line

```sh
npx -y github:saptam-labs/pagecard-browser sightsmith doctor
```

No clone, no path to type. That line fetches this repository and runs the desktop agent; it needs Python 3.9 or newer, which is the only thing the agent itself requires. Swap `doctor` for any of its commands: `demo` runs the whole loop on a mock screen with no key, `do` runs one local command with no model at all.

**The rule for every repository we publish: it installs in one paste. If it cannot, it is not finished.**

The Android app is the exception, and it is a different kind of thing: it ships as an APK built by GitHub Actions, not as a command. Download it from the newest green **android** run under Actions, artifact `sightsmith-debug-apk`, then follow [sightsmith/android/README.md](sightsmith/android/README.md) for the two settings Android needs before it works.

## The one thing worth knowing

Nothing here is announced or published. Each folder says what works, what is written but
unrun, and what does not work yet, and those three are kept apart on purpose.
