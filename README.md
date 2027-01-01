# saptam-labs

Small, free tools that let an agent work on a real device without a paid key, and the research
behind them. One folder per project; each folder's README says what it is, its status, and how
to run it.

| Project | What it is | Status |
| --- | --- | --- |
| [browser/](browser/) | An AI-first browser for PC and Android that works from existing sign-ins with no API keys: page-card protocol, encrypted local vault, pacing layer, on Chromium | Design stage, documents only |
| [sightsmith/](sightsmith/) | An agent with a pluggable model, a check after every action, and the failures of the existing Skydive clones as its specification. Android app and desktop | 0.2.0. Providers, loop, safety and verification tested; the Android app builds and its unit tests pass in CI, but it has not been run on a phone yet; the Windows layer is written, not run |
| [skills/](skills/) | An agent-skill format and toolkit, with the research on how the existing ones are built and where they break | Research written (README and proposal), nothing built |

## The one thing worth knowing

Nothing here is announced or published. Each folder says what works, what is written but
unrun, and what does not work yet, and those three are kept apart on purpose.
