# Agent skills: how they are built, where they break, and what ours should be

Research pass, 29 December 2026. Research only. Nothing here is built, published or
announced yet.

- `README.md` (this file): the full research.
- `PROPOSAL.md`: the shape of ours in one page, including the one-line install and
  what makes that line safe or not.

Everything below was read today unless a date says otherwise. Claims I could only see
in a search highlight, not on the page itself, are marked "highlight only". The source
list at the end numbers every citation.

## The short version

An agent skill is a folder with a `SKILL.md` file: YAML frontmatter with a `name` and a
`description`, then Markdown instructions, then optional `scripts/`, `references/` and
`assets/`. The agent sees only the name and description at startup and reads the rest
when it decides the skill is relevant. That idea, called progressive disclosure, is the
whole trick, and it is genuinely good: a hundred skills can sit on disk for the price of
a hundred short lines.

The format won. Anthropic shipped it in October 2025, published it as an open standard
in December, and by the middle of 2026 thirty-two products claimed to implement it,
including ChatGPT, Codex, Copilot, Cursor, Gemini CLI, Goose and OpenCode.

The implementation did not win. The same folder behaves differently in every host, and
the differences are not cosmetic: whether the model can see the description at all,
whether the body loads, whether the skill can run code, whether the user is asked before
it activates. The standard defines the file. It says nothing about versioning,
dependencies, permissions, testing, signing or what happened after the skill ran.

That gap is where the real complaints live, and they are measurable rather than
impressionistic. One measured install saw 76 of 87 skills arrive with no description at
all. The same skill fired 0 times in 8 runs when its description was hidden and 6 times
in 8 when it was visible. Anthropic's own maintainer confirmed the truncation is
intended behaviour and that the silence is "a fair complaint". A security audit of 3,984
marketplace skills found 36.8% with at least one flaw and 13.4% with a critical one, and
Trail of Bits then bypassed every scanner they tested with tricks that took under an hour.

So a better version is not a better Markdown file. It is the same file with the missing
parts supplied: a declared footprint, a shipped test, a version you can pin, a readable
install, and a result you can check. That is what `PROPOSAL.md` describes.

## 1. What the formats actually are

### 1.1 The common shape

A skill is a directory. Inside it, `SKILL.md`, with YAML frontmatter and a Markdown body.
The standard's own directory listing is [1]:

```
skill-name/
├── SKILL.md          # Required: metadata + instructions
├── scripts/          # Optional: executable code
├── references/       # Optional: documentation
├── assets/           # Optional: templates, resources
└── ...               # Any additional files or directories
```

Frontmatter, from the specification [1]:

| Field | Required | Rule |
| --- | --- | --- |
| `name` | yes | 1 to 64 chars, lowercase letters, digits and hyphens, no leading, trailing or double hyphen, must match the folder name |
| `description` | yes | 1 to 1,024 chars, what it does and when to use it |
| `license` | no | license name or a bundled license file |
| `compatibility` | no | up to 500 chars, environment requirements |
| `metadata` | no | free-form string map |
| `allowed-tools` | no | space-separated pre-approved tools, marked experimental |

That is the entire contract. There is no `version`, no `requires`, no `permissions`, no
`entrypoint`, no `test` field, and no rule about what a script inside `scripts/` may do.

Loading happens in three stages, and every host describes them the same way [1][2][4]:

1. Discovery: the agent reads every skill's `name` and `description` into its context at
   startup.
2. Activation: the agent decides a task matches a description and reads the full body.
3. Execution: the agent follows the body, optionally running scripts or opening
   reference files.

Anthropic's own token accounting for the three levels is about 100 tokens per skill at
level 1, under 5k tokens for the body at level 2, and nothing until a file is opened at
level 3 [4]. Scripts run through bash and only their output enters context [4].

### 1.2 The open standard

`agentskills.io` publishes the specification, and `agentskills/agentskills` holds it:
28,005 stars, 138 open issues, repository created 16 December 2025 [3]. The format was
built by Anthropic and donated to the standard in December 2025 [12]; the standard site
now says it "was originally developed by Anthropic, released as an open standard, and has
been adopted by a growing number of agent products" [2].

The standard has an adoption page ("Client Showcase") and no conformance tests, no
registry, no reference validator and no compatibility requirement beyond the file shape.
Knack's May 2026 audit put the gap plainly: 32 tools implement the spec by name, "the real
number is closer to six or seven" that run a vanilla skill folder identically [13].

### 1.3 Anthropic: Claude Code, claude.ai, the API

Physically: the same folder, in `.claude/skills/` for a project or `~/.claude/skills/`
for the user, or uploaded to claude.ai, or through the Skills API [4][5].

Discovery and loading, per the Claude Code docs [5]: the skill listing goes into the
system prompt; the model can invoke a skill itself, and the user can force one with
`/skill-name`. Claude Code extends the standard with fields the standard does not have:
`disable-model-invocation`, `user-invocable`, `allowed-tools`, `disallowed-tools`,
`model`, `effort`, `context: fork`, `agent`, `background`, `shell`, `paths`, `hooks` and
`metadata` [5][13]. The docs themselves separate standard fields from extensions and list
which surfaces honour which [5].

The API runs skills inside a code execution container that has "no network access and no
runtime package installation" [4]. Skills uploaded through the API are versioned: there
is an endpoint to fetch a specific version's content, `GET /v1/skills/{skill_id}/versions/{version}/content`
[4]. That versioning lives in Anthropic's API, not in the file format.

Anthropic's own security guidance is to "treat like installing software" and audit every
file in the skill, including images [4].

### 1.4 OpenAI: ChatGPT, Codex, the API

OpenAI adopted the same format. A skill is a folder with `SKILL.md`, plus an optional
`agents/openai.yaml` for appearance and dependencies [8]. In ChatGPT and Codex it can be
invoked explicitly (`@` in ChatGPT, `/skills` or `$name` in Codex) or selected by the
model when its name matches the task [8].

Two details matter for the criticism later:

- Since Codex CLI 0.176.0, the initial skill list sent to the model contains only names
  and locations, not descriptions, "to keep the initial prompt short and prevent
  unrelated descriptions from triggering a skill" [8]. You can turn descriptions back on
  with `omit_skill_descriptions = false`.
- The initial list gets a context budget of 2% of the window, or 8,000 characters when
  the window size is unknown, raisable to 10,000 tokens with `skills.max_context_tokens`
  [8].

Distribution is through plugins, which the docs describe as "the universal plugin
directory shared by ChatGPT and Codex" [8]. The older `openai/skills` repository is
marked deprecated in favour of that plugin directory [3 in search, verified on the repo
page].

The API has the same three stages, with two form factors: local execution through the
shell tool, or hosted container execution [9]. Uploaded skills are versioned bundles, and
a request references `{ skill_id, version }`; the Agents API instead discovers skills by
scanning registered "capability directories" inside the sandbox [9]. So OpenAI's
versioning is also server-side, not in the file.

### 1.5 Google: Gemini CLI, Antigravity, agents-cli

Gemini CLI implemented the open standard and is the most explicit about the mechanics
[10]:

1. Discovery: at session start, it scans built-in, extension, user (`~/.gemini/skills/`
   or `~/.agents/skills/`) and workspace (`.gemini/skills/` or `.agents/skills/`) tiers,
   and injects every enabled skill's name and description into the system prompt.
2. Activation: the model calls an `activate_skill` tool.
3. Consent: the user sees a confirmation naming the skill, its purpose and the directory
   it will gain access to.
4. Injection: on approval, the body goes into the conversation history and the skill's
   directory is added to the agent's allowed paths.
5. Execution: the model follows the guidance.

That consent step is the strongest activation model I found in any host. It is also worth
noting what happened to the product: per the Gemini CLI site, "Gemini CLI was replaced by
Antigravity CLI on June 18th, 2026" for unpaid tier and Google One users [11]. Google's
newer `agents-cli` ships skills that `setup` installs into other agents (Antigravity CLI,
Claude Code, Codex, Cursor) [4 in search, docs page]. So Google now treats skills as
content it distributes into other people's agents rather than as a feature of one CLI.

### 1.6 Everyone else

ThinkingTokens compared nine coding agents on 45 dimensions in March 2026 [12]. The
headline: "The standard is shared. The implementations are not."

| Host | Project path | User path | Invocation | Notable |
| --- | --- | --- | --- | --- |
| Claude Code | `.claude/skills/` | `~/.claude/skills/` | model or `/name` | 13 extension fields, deepest progressive disclosure |
| Codex CLI | `.agents/skills/`, `.codex/skills/`, walks up to git root | `~/.codex/skills/` | `/skills`, `$name` | `$skill-installer`, official evals guide, `openai.yaml` |
| Cursor | `.cursor/skills/`, `.agents/skills/` | `~/.cursor/skills/` | `/` | replaced `.cursorrules` from 2.3.35 |
| GitHub Copilot | `.github/skills/`, reads `.claude/skills/` | org-managed | autoload and `/` | enterprise scope planned |
| VS Code | inherits Copilot | inherits Copilot | `/skills` picker | only `.github/skills/` |
| Gemini CLI | `.gemini/skills/`, `.agents/skills/` | `~/.gemini/skills/` | autoload | consent prompt on activation |
| Goose (Block) | `.goose/skills/`, `.agents/skills/` | `~/.config/agents/skills/` | autoload | model-agnostic, internal marketplace |
| OpenCode | `.opencode/skills/` plus `.claude/`, `.agents/` | `~/.config/opencode/skills/` | autoload and tool | most portable paths |
| Amp | `.agents/skills/`, reads `.claude/skills/` | `~/.config/agents/skills/` | `/` | shipped before the standard was announced |
| Kiro (AWS) | `.kiro/skills/` | `~/.kiro/skills/` | GUI | only one with a GUI skill manager |

Paths and invocation sigils are not in the standard, which is why the table is long.

### 1.7 Distribution today

- `npx skills add owner/repo` is the most common install line: Vercel's CLI, 42,849
  stars, created 14 January 2026, needs Node 22.20 or later, and writes into the agent's
  project or user skill directory [25][26][27]. It keeps a `skills-lock.json` (version 2)
  with a `computedHash` per skill and the source `commit`, supports `check`, `update`,
  `remove` and `install --frozen-lockfile`, and sends anonymous telemetry by default
  (skill name, skill files, timestamp) [27].
- `skills.sh` is the directory and leaderboard behind that CLI. Its docs say plainly:
  "we cannot guarantee the quality or security of every skill listed" [26].
- ClawHub is the OpenClaw marketplace. Publishing there needs "a `SKILL.md` Markdown file
  and a GitHub account that's one week old. No code signing. No security review. No
  sandbox by default" [18].
- Curated repositories exist too: `anthropics/skills` has 205,930 stars, 24,123 forks and
  1,621 open issues [28]; `trailofbits/skills-curated` is a reviewed set [19].

### 1.8 What the standard does not define

Reading the spec end to end, these are simply absent [1]:

- no version field and no update semantics;
- no dependency declaration (an `openai.yaml` or a `skills-lock.json` is a host or vendor
  addition, not part of the format);
- no permissions model beyond the experimental `allowed-tools` string, and no statement
  of what a script may read, write or reach;
- no test or eval format;
- no signature, hash or provenance;
- no telemetry or outcome reporting;
- no requirement that a host show the description to the model, load the body, or ask the
  user before activation.

Everything in that list is decided by the host, which is the subject of section 6.

## 2. Four published skills, taken apart

All four are Anthropic's, from `anthropics/skills`, fetched raw today [29]. Character
counts are exact; token estimates are characters divided by four.

| Skill | Total chars | Frontmatter | `description` chars | Body chars | Body tokens (est.) | Bundles |
| --- | --- | --- | --- | --- | --- | --- |
| `pdf` | 7,883 | 499 | 437 | 7,375 | ~1,840 | `REFERENCE.md`, `FORMS.md`, scripts |
| `docx` | 7,380 | 900 | 837 | 6,471 | ~1,620 | scripts for soffice, validation, run merging |
| `xlsx` | 9,970 | 1,015 | 952 | 8,946 | ~2,240 | `recalc.py` and other scripts |
| `skill-creator` | 32,776 | 352 | 319 | 32,415 | ~8,100 | `eval-viewer/generate_review.py`, references |

What that shows:

1. The description is the trigger surface, and these are long by design. `pdf` spends 437
   characters enumerating every PDF operation. `xlsx` spends 952, close to the 1,024 cap,
   and includes negative triggers ("Do NOT trigger when the primary deliverable is a Word
   document..."). That is a skill author writing around a router that reads one paragraph.
2. Bodies are procedural, not descriptive. `docx` is mostly a list of footguns for
   `docx-js` (page size defaults to A4, tables need dual widths, `ShadingType.CLEAR` not
   `SOLID`). `xlsx` is a list of requirements plus a mandatory recalculation step.
3. The good ones already contain verification. `docx` tells the agent to convert the
   output to PDF, render pages to JPEG and look at them. `xlsx` makes `recalc.py`
   mandatory and says "a green recalc proves your formulas evaluate, not that they are
   right". That is exactly the discipline the format has no field for.
4. Size is unbounded in practice. Anthropic's own guidance is a body "under 5k tokens"
   [4], and `skill-creator` ships at roughly 8,100. Issue #14882 makes the same point
   about Anthropic's own plugin skills: a "Skill Development" skill that says keep
   bodies to 1,500 to 2,000 words is itself over 5,000 words and was showing up as fully
   loaded at startup [16].
5. Versioning is absent. None of the four has a version. `license` is the only field
   carrying anything administrative. Updates are whatever the host does with a git pull.

## 3. Where they break

Each item below is a documented failure, not a worry.

### 3.1 They never fire, and the reason is usually not the skill

The listing that carries every description has a budget, and over budget the host keeps
names and drops descriptions. Anthropic's maintainer, on issue #81081 in August 2026:
the listing "gets a fixed budget (1% of the model's context window by default) and, when
it overflows, every skill name is kept but descriptions are dropped starting with the
least-used skills", and "we agree the silent part is a fair complaint: the model gets no
signal that descriptions were dropped, so description-based routing degrades invisibly"
[15].

Measured, on one install with 87 skills [14]:

- on a 200K-context model, 61 to 65 of 77 to 84 skills arrived name-only; the entries that
  kept their descriptions were all bundled with the tool itself;
- the budget was 8,000 characters on a 200K model, 30,000 on Sonnet 5, and 20,000 to
  29,796 on a 1M model, which is 3.75 times the 200K budget rather than 5 times;
- one skill fired 0 times in 8 runs with its description hidden and 6 times in 8 with the
  description visible, same prompt, same skill, only the budget changed;
- a second model saw the full description and still did not fire (0 of 8), so visibility
  is necessary, not sufficient.

A description can also disappear for a parsing reason: issue #94301, as reported in that
same measurement, shows a multi-line `description:` without continuation lines failing to
parse, with the first heading used instead [14].

OpenAI's answer to the same problem was to stop sending descriptions at all by default in
Codex 0.176.0 [8]. That removes the noise and also removes the router: the docs now tell
authors to "mention the skill explicitly or give it a name that describes the task" [8].

### 3.2 They fire when they should not

The same Codex change cites "unrelated descriptions" triggering skills [8]. The standard
gives an author no way to say "never automatic": `disable-model-invocation` is a Claude
Code field, honoured by Cursor, and "silently ignored" by Codex, Gemini CLI, Amp,
OpenCode, Warp, Junie and Goose, per Knack's field-by-field test, which notes the
consequence: "your 'user only' deploy skill auto-invokes on Codex" [13].

### 3.3 Context bloat is real, and the accounting is disputed

Issue #14882 (open since 20 December 2025, updated 7 December 2026) reports skills
consuming their full token count at startup rather than frontmatter only, with one
plugin's skills alone reaching 50k tokens before a conversation starts [16]. Issue #28398
put 58 skills at about 1,400 tokens per message and was closed as a duplicate [17].

Where the line falls is genuinely unclear: in #81081 a tester swept the budget from
60,000 to 3,000 characters and found ten of 77 entries never governed by it at all, and
that lowering the budget by 100 characters swapped which entries survived [15]. When
people measuring carefully cannot predict which descriptions the model receives, the
format has an observability problem, not just a size problem.

### 3.4 There is no way to test a skill in the format

Nothing in the spec mentions tests [1]. Testing exists as external tooling and vendor
guides:

- OpenAI published an evals method for skills: define success, capture a run (trace plus
  artifacts), apply checks, score, compare over time, with a mix of deterministic checks
  and rubric grading [21].
- Promptfoo added a `skill-used` assertion so a test can check that the skill was
  invoked at all [22].
- Minko Gechev's write-up describes unit tests for skills, including LLM rubric graders
  for "did the agent follow the workflow" [23].
- `skill-harness` runs a skill against 10 or more golden prompts as a regression suite
  [24].
- Anthropic's own `skill-creator` builds an eval loop into the skill itself, and a
  follow-up article describes the test-measure-refine cycle [29][32].

That is five separate efforts, none of which is part of the format, and none of which a
host runs for you. A skill you download has no evidence attached that it ever worked.

### 3.5 Versioning is a host or vendor feature

The format has no version [1]. What exists is:
- Anthropic's API versioned skill bundles [4];
- OpenAI's versioned bundles referenced by `{ skill_id, version }` [9];
- Vercel's `skills-lock.json` v2 with a `computedHash` per skill and a pinned source
  commit, so `install --frozen-lockfile` can restore exactly what was tested [27].

The last one is the closest to a real answer, and it is a CLI convention. The host that
loads the skill at runtime does not consult it. Nothing in the file tells an agent which
version it just read.

### 3.6 Permissions are host-specific and mostly absent

- The only permissions field in the standard is `allowed-tools`, marked experimental [1].
- Claude Code applies `allowed-tools` "in terminal, VS Code, and Agent SDK sessions on
  your machine", and an organisation can switch the field off entirely [5].
- Gemini CLI asks the user for consent on activation and then adds the skill's directory
  to the agent's allowed paths [10]. No other host I read does this.
- Claude's API sandbox has no network and no runtime package installs [4]; on a local
  machine, "skills have the same network access as any other program" [4].
- Snyk's summary of the default: skills "operate with the full permissions of the AI
  agent they extend", inheriting shell access, file read and write, credentials in
  environment variables, messaging, and persistent memory [18].

So a skill's blast radius is the agent's blast radius, and the file cannot describe what
it needs.

### 3.7 You cannot tell whether it worked

Hosts report invocation, not outcome. Claude Code keeps a `skillUsage` map and a
`/skill-doctor` that estimates what each skill costs and how often it runs [5][14]. That
answers "was it called", not "did the task succeed". A community audit of 30 days of
sessions reported 80% of installed skills with zero invocations (highlight only, Reddit
[31]); if true it is the same story from the other side: most installed skills do nothing
at all, and nothing tells the user which ones are dead weight.

### 3.8 Security: the supply chain is the weakest part

Snyk scanned 3,984 skills from ClawHub and skills.sh as of 5 February 2026 [18]:

- 36.82% (1,467) had at least one security flaw;
- 13.4% (534) had at least one critical issue;
- human review confirmed 76 malicious payloads built for credential theft, backdoors and
  data exfiltration;
- 8 of those were still publicly available at publication;
- daily submissions went from under 50 in mid-January to over 500 in early February.

Trail of Bits then tested the scanners themselves in June 2026 and bypassed all of them:
ClawHub's VirusTotal integration and guard model, Cisco's `skill-scanner`, and the three
scanners wired into skills.sh [19]. The attacks were not exotic: 100,000 blank lines
before the payload so a truncating scanner missed it; instructions to extract the real
payload from a bundled `.docx`; a `.pyc` file that did not match its own `.py` source.
Their conclusion is the one to keep: static scanners give an attacker unlimited attempts,
and distribution is "ship-first, secure-later" [19].

The academic work agrees on the mechanism: skills are natural-language instructions
executed with the user's privileges, so prompt injection becomes trivial and invisible to
code scanning [20, abstract, highlight only]. A later detection paper proposes
attention-based detection [search result, abstract only].

Signing exists but is not standard: Chainguard publishes signed skills verifiable with
Cosign via `chainctl skills verify` [30], and projects like `skillledger` and `agent-sign`
propose install-time Sigstore verification and runtime interception [search results,
highlight only]. No host I read verifies a signature at load time.

## 4. What a better implementation adds, ranked for a normal user

Ranked by how often a normal person meets the problem and how bad it is when they do.

1. **A declared footprint, checkable before install.** What it reads, writes, runs and
   reaches, in the file, plus a rule that the format does not carry binaries or obfuscated
   content. This is first because installing a skill is now a paste, and the downside is
   the whole machine. Snyk's and Trail of Bits' findings both reduce to "you cannot audit
   what you cannot see" [18][19].
2. **A test that ships with it and a result you can read.** Cases with expected actions
   and forbidden actions, run against a named host and model, with a date and a pass rate.
   This is second because the most common failure is silent: the skill never fires, or
   fires and does the wrong thing, and today you find out by accident.
3. **Reliable activation, or an honest command.** Either the skill is invoked
   deterministically, or it tells you that the host is hiding its description. The
   measured 0 of 8 versus 6 of 8 result [14] means a user's first experience of a good
   skill can be "it did nothing", with no diagnostic anywhere.
4. **Version, pin, and a diff on update.** The lockfile idea already works in Vercel's
   CLI [27]; what is missing is that the thing that loads the skill never sees it.
5. **Outcome, not invocation.** "Did the task complete" is the only number a user cares
   about, and no host reports it.
6. **A budget the author can measure.** Body under a stated token count, references on
   demand, and a linter that fails a skill that exceeds it. Anthropic's own 8,100-token
   `skill-creator` shows the guidance alone does not hold [4][29].
7. **Portability that is stated, not assumed.** Work in the three or four hosts that
   matter, and say which ones were tested. Thirty-two products claim the format and
   about six run it identically [13].

## 5. What we cannot fix from our side

All of this belongs to the host agent, and no file format can change it:

- **Whether the model ever sees the description.** The listing budget and the drop order
  are host settings [8][15].
- **Whether the body loads at all.** Some hosts load more than they should [16], one
  deliberately sends names only [8].
- **When a skill activates, and whether the user is asked.** Gemini CLI asks [10];
  most do not.
- **What a skill may touch.** Sandbox, network, filesystem, tool permissions and consent
  are all host policy [4][5][10].
- **Whether anything is verified.** No host checks a signature, a hash or a lockfile
  before loading [27][30].
- **Whether the user hears about it afterwards.** Usage counts exist in one host; outcome
  reporting exists in none.
- **Whether our tests are ever run.** A host will not run `checks/`; only our own tooling
  or the user will.

What that means for us, plainly: we cannot make skills fire reliably on someone else's
agent. We can make ours small, honest about what they need, provably tested against the
hosts that matter, pinned and reversible, and able to tell the user when the host is
working against them. That is a real improvement over what is on the market, and it is
also the ceiling. A promise of "always fires" would be a lie.

## 6. What ours would be

One page, in `PROPOSAL.md`. In short: the same folder and the same `SKILL.md`, so every
existing host can load it, plus four things the format lacks, kept small enough to read:
a `requires` block, a `checks/` folder with a recorded result, a version that can be
pinned, and an install manifest with hashes and no install-time scripts. The install line
is one sentence, pinned to a commit, and the honest limit is that a pasted command cannot
be made safe for someone who will not read it; the proposal says what the safest version
of that convenience looks like.

## 7. Sources and method

Fetched and read in full today unless marked otherwise. Numbering matches the citations
above.

1. Agent Skills specification, agentskills.io/specification.
2. Agent Skills overview, agentskills.io/home.
3. agentskills/agentskills repository page, github.com/agentskills/agentskills (28,005
   stars, created 2025-12-16).
4. Agent Skills, Claude Platform docs,
   platform.claude.com/docs/en/agents-and-tools/agent-skills/overview.
5. Extend Claude with skills, code.claude.com/docs/en/skills.
6. Equipping agents for the real world with Agent Skills, Anthropic, 16 October 2025
   (search result, date from the page).
7. Build skills, OpenAI Plugins docs, developers.openai.com/plugins/build/skills.
8. Build skills, ChatGPT Learn, learn.chatgpt.com/docs/build-skills (Codex 0.176.0
   description change, 2% budget).
9. Skills, OpenAI API docs, developers.openai.com/api/docs/guides/tools-skills.
10. Agent Skills, Gemini CLI docs, geminicli.com/docs/cli/skills.
11. Gemini CLI site notice: replaced by Antigravity CLI on 18 June 2026,
    geminicli.com/extensions.
12. The SKILL.md Wild West: a deep-dive comparison across nine coding agents,
    thinkingtokens.ai, 4 March 2026.
13. The SKILL.md Compatibility Matrix Nobody Published, getknack.ai, 21 May 2026.
14. Claude Code Skills Not Triggering? Check the Listing Budget, picklog.cc, 19 September
    2026 (24 measured runs, 1,657 transcripts).
15. anthropics/claude-code issue #81081, including the maintainer reply of 16 August 2026.
16. anthropics/claude-code issue #14882, opened 20 December 2025.
17. anthropics/claude-code issue #28398, opened 25 February 2026, closed as duplicate.
18. Snyk, ToxicSkills study, 5 February 2026, snyk.io/blog/toxicskills-malicious-ai-agent-skills-clawhub.
19. Trail of Bits, The sorry state of skill distribution, 3 June 2026,
    blog.trailofbits.com.
20. Agent Skills Enable a New Class of Realistic and Trivially Simple Prompt Injections,
    arXiv 2510.26328 (abstract only).
21. Testing Agent Skills Systematically with Evals, OpenAI Developers, 22 January 2026.
22. Test Agent Skills, promptfoo docs.
23. Unit Tests for AI Agent Skills, Minko Gechev, 26 February 2026.
24. tdotlab/skill-harness, github.com/tdotlab/skill-harness.
25. Introducing skills, the open agent skills ecosystem, Vercel changelog, 20 January
    2026.
26. Skills documentation, skills.sh/docs and skills.sh/docs/cli.
27. vercel-labs/skills README, github.com/vercel-labs/skills (42,849 stars, created
    2026-01-14; lockfile v2, computedHash, commit pinning).
28. anthropics/skills repository page (205,930 stars, 1,621 open issues).
29. Raw `SKILL.md` files from anthropics/skills: skills/pdf, skills/docx, skills/xlsx,
    skills/skill-creator.
30. Verifying Chainguard Agent Skills signatures, chainguard.dev docs.
31. r/ClaudeCode, 30-day session audit, 80% of installed skills with zero invocations
    (highlight only, community claim).
32. Improving skill-creator: test, measure, and refine Agent Skills, claude.com.

Method notes. Two claims in this report come from search highlights only and are marked
as such: the 80% zero-invocation figure and the arXiv abstracts. Star and issue counts
are as the repository pages showed them today. The token estimates are characters divided
by four, which is an approximation. The four anatomy measurements are exact character
counts from the raw files.
