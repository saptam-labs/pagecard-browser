# Android first: the plan

29 December 2026. Written after the platform order changed: Android first, then the
browser, then the desktop layer. Nothing here is built yet; this is the plan and the
evidence behind it, so the next commit is code rather than a guess.

The desktop layer in `sightsmith/` stays in the repository, unchanged, and drops to last.

## 1. How an Android agent reads the screen and acts on it

**Reading.** Not pixels. An `AccessibilityService` with `canRetrieveWindowContent="true"`
receives `AccessibilityNodeInfo` trees: for every visible control you get its text, its
content description, its view id, its class, its bounds and whether it is clickable. That
is exactly the shape Sightsmith already wants, because it is a list of named elements
rather than a picture, so the element-identity design carries over instead of being
reinvented.

- The service is declared in the manifest with `BIND_ACCESSIBILITY_SERVICE` and a config
  file that sets `canRetrieveWindowContent` and `canPerformGestures`.
  https://developer.android.com/guide/topics/ui/accessibility/service
- The tree is text. A full screen is usually a few kilobytes to a few tens of kilobytes,
  against a few hundred kilobytes for a screenshot, which matters for data and for the
  model's context.

**Acting.** In order of preference:

1. `AccessibilityNodeInfo.performAction(ACTION_CLICK)` on the node that matches the named
   element. This is the Android equivalent of our element target: it is an action on a
   named control, not a coordinate.
2. `ACTION_SET_TEXT` for text fields, which is faster and more reliable than typing.
3. `ACTION_SCROLL_FORWARD` / `ACTION_SCROLL_BACKWARD` on a scrollable node.
4. `dispatchGesture()` with a tap or a swipe, only when there is no node to act on. This is
   the coordinate path, and it will be marked as fragile the way `kind=point` is on desktop.
5. `performGlobalAction(GLOBAL_ACTION_BACK / HOME / RECENTS)` for navigation.

**What it cannot see or do, honestly:**

- **Canvas, games, and custom-drawn screens.** If an app draws its own UI, the tree is
  empty or nearly so. Nothing can be clicked by name there. The fallback is a screenshot
  plus a coordinate, which is the weak path.
- **Secure windows.** `takeScreenshot()` returns `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW` for
  a window with `FLAG_SECURE`, so banking apps and DRM video cannot be captured at all.
  That is a good thing, and Sightsmith refuses those windows anyway.
- **Apps that hide their content.** `importantForAccessibility="noHideDescendants"` or a
  sparse tree makes an app unreadable. WebViews vary: some expose their DOM as
  accessibility nodes, some expose one blob.
- **The keyboard** is its own window, and typing through `ACTION_SET_TEXT` avoids it
  entirely, which is why it comes before gesture typing.
- **Some banking and payment apps detect that an accessibility service is enabled** and warn
  or refuse to run. Sightsmith's own blocklist already refuses those windows, so the two
  agree: it will not touch them.
- **System dialogs** (permission prompts, the power menu) are partly readable and mostly not
  actionable. Sightsmith stops and asks instead of guessing.

**Out of scope unless he asks:** root, `adb`/`uiautomator` over wireless debugging, and
Shizuku. All three need a second device, a pairing step that breaks on reboot, or root. The
accessibility service needs none of that.

## 2. What it needs from him

**Install.** There is no Play Store listing, so the APK is sideloaded: download it, tap it,
allow "install unknown apps" for the browser or file manager that opens it, and confirm the
Play Protect prompt.

**One extra step on Android 13 and later, which is where most sideloaded accessibility apps
die:** Android restricts some settings for apps installed outside a store, and accessibility
is one of them. The toggle is greyed out until he opens Settings > Apps > Sightsmith > the
three-dot menu > **Allow restricted settings**. Google's own page documents this and even
names accessibility as the example.
https://support.google.com/android/answer/12623953

**Enable the service.** Settings > Accessibility > Downloaded apps > Sightsmith > On. Android
will show its warning that the app can view and control the screen. That warning is accurate
and he should read it before saying yes.

**On a Redmi, three more switches, or HyperOS will kill it:**

- Autostart: allow Sightsmith to start itself.
- Battery saver: set Sightsmith to "No restrictions".
- Lock it in the recents screen so the cleaner leaves it alone.

His phone is a Redmi Note 15 5G on HyperOS, and aggressive background management is the
single most likely reason a working build appears broken.

**What breaks, and what the app does about it:**

- **The OS kills the service.** Low memory, a battery cleaner, a reboot, or the system
  disabling a service that misbehaves. The service is not a foreground service by itself, so
  it does not get the foreground exemption; a persistent notification from the app helps but
  is not a guarantee.
- **The app must not pretend.** If the service is not connected, every command says so and
  nothing is attempted. If it dies mid-task, the task stops at the last verified step, and
  reopening the app offers to resume from there rather than starting over.
- **Reboot.** Android normally re-enables an accessibility service after a reboot if the user
  enabled it, but OEM cleaners can turn it off. The app checks on start and says which of the
  three switches is off.

## 3. The provider layer, and whether a screenshot loop is viable

The provider layer carries over as a **design**, not as code: Android has no Python, so the
adapters are re-implemented in Kotlin. The shapes stay identical, because they are just HTTP
JSON: `gemini` (`generateContent` with `inline_data`), `openai` (any `/chat/completions`
with a data-URL image), `anthropic` (Messages API with a base64 image block). The privacy
line per provider, the one-line-before-first-send rule and the budget stay as they are.

**A screenshot per step is not viable as the default, for three measured reasons:**

1. **Rate.** `AccessibilityService.takeScreenshot()` refuses a second call within 333 ms;
   the constant is `ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS = 333` in AOSP,
   and the error code is `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT`.
   https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/accessibilityservice/AccessibilityService.java
   That is not a hard limit on a task, but it rules out anything that looks continuous.
2. **Data.** A 1080x2400 screen at half scale is roughly 540x1200, about 100 to 300 KB as
   PNG, per step. Ten steps is a few megabytes on mobile data, every time.
3. **Battery.** Encoding and uploading a screenshot costs far more than reading a node tree,
   and the network call dominates either way.

So the default is the **node tree as text**, and a screenshot is taken only when the tree is
empty, or when he explicitly asks to look at the screen. That is also the privacy answer: the
thing that leaves the phone is text, not a picture of his screen.

## 4. What survives from Sightsmith, and what is Android-only

**Survives, as shared specification (and where it can, as code):**

| Piece | How it carries over |
| --- | --- |
| Action vocabulary | Same eight actions: click, move (tap), type, key, scroll, open, wait, done |
| Validation | Same rules: unknown type refused, empty target refused, oversized text refused, out-of-range wait refused |
| Safety gate | Same 19-language word lists, same credential and payment blocklist, same fail-closed confirmation |
| Verification | Same idea, different sensor: the node tree digest before and after, instead of a pixel digest. `unchanged` still means "not reported as done" |
| Element identity | Stronger than on desktop: a node has a view id, a class and a label, and it is re-resolved at action time |
| Providers | Same three adapters, same privacy lines, same one-line rule |
| Budget | Same daily and per-minute ceiling |

**Android-only:** the AccessibilityService itself, the permission and restricted-settings
flow, the foreground notification, the node-to-element mapping, gesture dispatch, and the
OEM battery switches.

**Desktop-only, and now last:** `WindowsPlatform`, the GDI capture, SendInput, UI Automation
lookup. Unchanged in the repository, and still unrun on Windows.

## 5. The smallest thing he can install and try

**v0.1 of the Android app, one screen and one service:**

- A single text box: type an instruction, press Go.
- It reads the current screen's node tree, asks the chosen provider for one action, performs
  it, re-reads the tree and reports **verified** or **unchanged** with the reason.
- Local commands with no model and no network: back, home, recents, scroll up and down, tap a
  named control, open an app by name. These work before any key is entered.
- A persistent notification with Stop, and a Stop on the screen.
- The provider line and the screen-leaves-the-phone question, asked once, before the first
  model step.

**What it will not do in v0.1:** voice, screenshots as the default, tasks longer than eight
steps, scheduled or background tasks, the browser integration, and anything on a secure
window.

**How it gets built.** There is no Android SDK on this machine and no room for one (1 CPU,
1.9 GB). The build runs in GitHub Actions on the public repository, which is free for public
repos, and produces a debug APK as a workflow artifact. Downloading an artifact needs him
signed in to GitHub, which he already is. No release is published and nothing is announced.

## What I would do, in order

1. The Kotlin app skeleton: service declaration, config, the node-tree reader, the tree
   digest, and the local commands. Testable here only by unit tests on the tree-to-elements
   function, which is pure Kotlin over a parsed structure.
2. The provider adapters in Kotlin, with the same three shapes and the same privacy lines.
3. The loop: validate, act, re-read, verify, stop after three repeats.
4. The CI workflow that produces the APK, then a run on his phone, then fix what breaks.

Step 4 is where the real work starts, and it needs his phone, not more code from me.
