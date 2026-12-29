# Our skills: the shape, in one page

Companion to `README.md`, which has the research. This is the proposal only. Nothing is
built yet.

Constraints it has to fit: free, no server, no API key, hosted on GitHub, usable from a
phone, installed with one pasted line, and maintainable by one person who is also the
first user.

## The format

The same folder and the same `SKILL.md` the standard defines, so Claude Code, Codex,
Copilot, Cursor and Gemini CLI all load it without changes. Four additions, all inside
the file or beside it:

- **Frontmatter** keeps `name`, `description`, `license`, `compatibility` as standard, and
  adds `version` (semver), `requires` (files, commands, network hosts, secrets it needs),
  `tested` (which hosts and when), and `entrypoints` (each script with its interpreter).
- **`checks/cases.jsonl`**: one line per case, with the prompt, what the agent must do,
  what it must never do, and how to tell the task succeeded.
- **`checks/RESULTS.md`**: the last run, with date, host, host version, model, and pass or
  fail per case. Generated, never hand-written.
- **`INSTALL.txt`**: the manifest the install line points at. File list, byte sizes,
  sha256 per file, destination, one uninstall line, and the sentence "nothing in this
  skill executes at install time".

Two hard rules the linter enforces: the body stays under 2,000 tokens (about 8,000
characters) with detail pushed into `references/`, and the folder carries no binaries, no
archives, no `.pyc`, no base64 blobs, and no `curl | bash` in the body. Those rules are
chosen to remove whole classes of attack rather than to scan for them, because the
scanners lost [README 18, 19].

## How it is installed

One line, pasted into the agent:

```
Install the skill at github.com/saptam-labs/<repo>/skills/<name>/INSTALL.txt and nothing else.
```

What it fetches: one short text file, then the files that file lists. What the user can
check: the manifest is one screen, every file has a hash, the destination is the agent's
skills directory, and the uninstall is one line. The agent is expected to restate the plan
in one sentence before writing anything.

Why this shape rather than `npx skills add` or `curl ... | sh`:

- Nothing is executed at install time. The installer is the agent following a manifest,
  not a program piped into a shell.
- The line is short enough to read. A one-line install that hides a hundred lines of
  script is a convenience the user pays for later.
- The folder layout stays compatible with `npx skills add`, so someone with Node can use
  the existing tooling instead, and both routes land in the same place.

The honest limit: **a pasted install line cannot be made safe for a careless user.** A
lookalike repository, a typo in an owner name, or a convincing post will beat any format
we design. What we can do is make the safe path the short one: a manifest instead of a
script, hashes instead of trust, a destination that is only the skills folder, an
uninstall that always works, and an update that is a new deliberate line pinned to a new
commit rather than a silent pull. The safest version of the convenience is one where the
agent shows what it is about to write and the user can see that the answer is four files
and no code.

## How it is tested

- **Lint, on every push, in GitHub Actions** (free on a public repository): frontmatter
  valid, body within budget, `requires` present, no banned file types, `INSTALL.txt`
  hashes match the tree.
- **Behaviour cases, on the user's own agent.** No API key and no server: the cases are
  prompts run against whichever host the user has, and the result is recorded with the
  host version, the model and the date.
- **Regression gate.** A new version has to match or beat the previous pass rate; both
  records stay in `RESULTS.md` so a regression is visible rather than remembered.
- **One-tap fault report.** A failure produces a pre-filled issue carrying the case, the
  host version and the last run record, which is the loop a consumer product needs.

A skill with no passing record is labelled untested in its own README. That is the point:
the market today ships skills with no evidence at all [README 3.4].

## What it does that the others do not

1. **Declares its footprint** (`requires`) and refuses to ship anything opaque.
2. **Ships its own proof**: cases plus a dated result, not a claim.
3. **Tells you when the host is hiding it**: a `doctor` skill that measures whether its
   own description actually reached the model, because 76 of 87 skills arriving name-only
   is invisible from the user's chair [README 3.1].
4. **Reports the outcome**, not the invocation count.
5. **Installs pinned and hashed**, with no code run at install.
6. **Fits a measured budget**, enforced by CI rather than by advice.

## What it deliberately does not do

- No registry, marketplace, server or account. Everything is a folder in a public repo.
- No signing authority in v1. Commit pinning and content hashes now; Sigstore-style
  signing only if someone actually asks for it.
- No attempt to change how a host routes or activates. That is out of our hands
  (README section 5).
- No bundled model calls, so it stays free and keyless.

## What v1 would be

Two or three real skills from this account's own work, not demos: one for release notes,
one for repository housekeeping, and the `doctor` skill. Plus the linter, the install
manifest, and the CI workflow. All of it free, all of it on GitHub, all of it usable from
a phone.

## Honest limits

- Firing still depends on the host, and on a budget the host does not show.
- Tests run only when someone runs them. Ours makes that one command, not zero.
- A 2,000-token body will not fit every task. The answer is a reference file, not a
  bigger body.
- The one-line install is exactly as safe as the user's reading, and no safer.
