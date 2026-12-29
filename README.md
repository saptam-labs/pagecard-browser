# pagecard-browser

An AI-first browser for PC and Android that works from the user's existing website
sign-ins, with no API keys. It is built on Chromium with our own layer on top:
a page-card protocol that hands the model a compact, machine-readable card of the
elements it can act on instead of screenshots and clicks, an encrypted local vault
that holds credentials and sessions on the device only, and a pacing layer that
keeps the agent from tripping a site by accident. There are no per-site scripts:
one general way of reading a page and acting on it, so it works on sites it was
never prepared for.

Status: design stage for the browser. Nothing of the browser is built or published
yet; this repository holds the documents. The one runnable piece is `sightsmith/`, a
desktop agent with a pluggable model, built on the same no-API-key thinking, and it is
separate from the browser rather than a step towards it.

## Docs

| Document | What it is |
| --- | --- |
| [docs/feasibility-2026-12-29.txt](docs/feasibility-2026-12-29.txt) | Feasibility and architecture pass, 29 December 2026: what was verified in our environment, the page-to-model measurements, the Android path, ranked difficulty, the proposed architecture, the general capability milestone, and what will not work |
| [docs/skydive-clones-2026-12-29.txt](docs/skydive-clones-2026-12-29.txt) | Research pass on OpenAI Skydive and the open-source clones: what Skydive is, what breaks in the clones, how they run without paid keys, and where a better implementation would differ |
| [sightsmith/README.md](sightsmith/README.md) | Sightsmith: a desktop agent with a pluggable model (Gemini, any OpenAI-compatible endpoint, Anthropic), verification after every step, and the clone flaws as its specification |
