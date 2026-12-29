# Android first: the plan

29 December 2026. Rewritten after the product shape was set: an Android APK, installed like
any app, that he speaks to, that carries out the whole task, and that answers him by voice.

The desktop layer in `sightsmith/` stays in the repository, unchanged, and drops to last.
Nothing below is built yet. This is the plan and the evidence behind it.

## 0. The shape, in one line

Install the APK, say what you want, watch it work the phone, hear it say what it did.

## 1. The APK, and how it gets built

This machine cannot build it: no Android SDK, no Gradle, 1 CPU and 1.9 GB of memory, which
is under what a Gradle build wants. So the build runs in GitHub Actions on the public
repository, which costs nothing for public repos.

**The workflow** (`.github/workflows/android.yml`), about twenty lines:

```yaml
on: [push, workflow_dispatch]
jobs:
  apk:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: '17' }
      - run: chmod +x ./sightsmith/android/gradlew
      - run: ./sightsmith/android/gradlew -p sightsmith/android assembleDebug
      - uses: actions/upload-artifact@v4
        with:
          name: sightsmith-debug-apk
          path: sightsmith/android/app/build/outputs/apk/debug/app-debug.apk
```

**No signing secrets are needed.** A debug build is signed by the Android Gradle Plugin with
a debug keystore that it generates itself on the runner. That is enough to install on his
phone, and it is why this can work with no accounts, no keystore file and no secrets in the
repository. A release-signed build would need a keystore, and that can wait.

**What he taps, in order.** Artifacts need a signed-in GitHub session with read access, and
GitHub keeps them for 90 days by default, so this has to be done while the run is recent:

1. On the phone, open `github.com/saptam-labs/pagecard-browser/actions` in the browser.
2. Tap the newest green run of "android".
3. Scroll to **Artifacts** and tap **sightsmith-debug-apk**. It downloads a zip.
4. Open the phone's File Manager, Downloads, tap the zip, **Extract**.
5. Tap `app-debug.apk`, then **Install**. Android asks to allow installs from that app the
   first time; Play Protect will warn that the app is unknown, and installing anyway is the
   expected step for a sideload.
6. Open Sightsmith, then do the two permission steps in section 2.

Steps 3 to 5 are the awkward ones on a phone. If the unzip step annoys him, the alternative
is a workflow step that copies the APK to a `dist/` path in the repository, which makes it a
single tap on a raw file. That is a published binary in a public repo, so it is his call and
I will not do it unasked.

## 2. Voice in, voice out

Both use Android's own engines. No third-party service, no key, no account.

**In.** `SpeechRecognizer`, which is the system recogniser behind the microphone key on the
keyboard. The app sets the language explicitly rather than trusting the device default.

- Language: `hi-IN` and `bn-IN` are supported by Google's recogniser and by the system TTS
  engine on essentially every phone sold in India, including his Redmi. English stays
  available, and the language is a setting, not a guess.
- **On-device or online.** `RecognizerIntent.EXTRA_PREFER_OFFLINE` asks for on-device
  recognition. Android reports `ERROR_LANGUAGE_UNAVAILABLE` when the language is supported
  but its model is not downloaded, and `ERROR_LANGUAGE_NOT_SUPPORTED` when it is not
  available at all; `SpeechRecognizer.triggerModelDownload()` can fetch the model.
  https://developer.android.com/reference/android/speech/SpeechRecognizer
  So the app does this: try on-device first when the setting says so, and if the model is
  missing, offer the download once, then fall back to the online recogniser, which needs a
  connection. If neither works, the text box is always there.
- Hindi and Bengali on-device models are a download, not a given. Saying that plainly is
  better than discovering it on his phone.

**Out.** `TextToSpeech`, also the system engine. `setLanguage()` returns `LANG_MISSING_DATA`
when the voice data is not installed and `LANG_NOT_SUPPORTED` when the language is not
available at all; `isLanguageAvailable()` can be checked first, and the app can open the
system's voice-data installer with `ACTION_INSTALL_TTS_DATA`.
https://developer.android.com/reference/android/speech/tts/TextToSpeech

- If Hindi or Bengali voice data is missing, the app says so once, offers the installer, and
  meanwhile speaks in the closest available voice and always shows the same words on screen.
- Every answer is on screen as well as spoken. Voice is the interface, not the only channel.

**What the voice actually says.** Not a chat reply. One sentence before an action ("Opening
Settings, then Display") and one at the end, built from the verified result: "Done, the
brightness is at 40 per cent", or "I could not do that: the screen did not change after I
tapped Display." That is the difference between a voice assistant and a voice wrapper around
a model that lies.

## 3. Doing the task

**Reading.** An `AccessibilityService` with `canRetrieveWindowContent="true"` gives a tree of
`AccessibilityNodeInfo`: text, content description, view id, class, bounds, clickable. That is
a list of named elements, not a picture, which is why the element-identity design carries
over from the desktop build instead of being reinvented.
https://developer.android.com/guide/topics/ui/accessibility/service

**Acting**, in order of preference: `performAction(ACTION_CLICK)` on the named node;
`ACTION_SET_TEXT` for fields; `ACTION_SCROLL_FORWARD`/`BACKWARD`; `dispatchGesture()` only
when no node exists; `performGlobalAction(BACK/HOME/RECENTS)`.

**What it cannot do, and where it stops and asks:**

- **Canvas and games.** If an app draws its own UI the tree is empty. No named element, no
  click. It stops and says it cannot see the screen, rather than guessing coordinates.
- **Secure windows.** A `FLAG_SECURE` window cannot be captured or read; the screenshot API
  returns `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW`. Banking, DRM and some chat apps are out,
  and the app refuses them before acting, as it already does on desktop.
- **Apps that hide their content** (`importantForAccessibility="noHideDescendants"`, sparse
  trees) are unreadable. Same answer: stop, say so.
- **System dialogs and permission prompts** are partly visible and mostly not actionable.
  The app asks him to do that step.
- **Anything that needs money, deletion, or a message sent** stops for a spoken yes, in his
  language, with the same 19-language word lists as the desktop build.

**Kept from sightsmith, because these are the parts that beat the clones:**

| Piece | On Android |
| --- | --- |
| Verification after every action | The node tree is digested before and after; no change means `unchanged`, never "done" |
| Element identity | Stronger here: a node has a view id, a class and a label, re-resolved at action time |
| Safety gate | Same blocklists, same 19 languages, same fail-closed rule |
| Confirmation | Spoken yes, or the screen's own button; no terminal, no action |
| Providers | Same three adapters, same privacy line once before the first send, same budget |
| Action vocabulary | click, tap, type, key, scroll, open, wait, done |

**New, Android-only:** the service and its config, the permission and restricted-settings
flow, the foreground notification with Stop, the node-to-element mapping, gesture dispatch,
the speech in and out, and the OEM battery switches.

## 4. What it needs from him, and what will break

**Install:** section 1.

**Two steps that decide whether it works at all:**

1. **Allow restricted settings** (Android 13 and later). A sideloaded app cannot turn on
   accessibility until he opens Settings > Apps > Sightsmith > three-dot menu > **Allow
   restricted settings**. Google documents this and names accessibility as the example.
   https://support.google.com/android/answer/12623953
2. **Enable the service:** Settings > Accessibility > Downloaded apps > Sightsmith > On.
   Android shows its warning that the app can view and control the screen. It is accurate.

**On a Redmi, three more switches or HyperOS will kill it:** allow Autostart, set the battery
saver to "No restrictions", and lock it in recents.

**What breaks:** the OS kills the service on low memory, after a reboot, or when a cleaner
runs. The app checks on start and names which switch is off. A task that dies mid-way stops
at the last verified step and can be resumed, and nothing is ever reported as done that was
not seen to happen.

## 5. The first APK he can install: what it will and will not do

**It will:**

- Install by sideload and ask for the two permissions above, with a screen that explains each.
- Take a spoken or typed instruction in English, Hindi or Bengali.
- Read the current screen, ask the chosen provider for one action, perform it, re-read the
  screen, and report **verified** or **unchanged** out loud and on screen.
- Run a task of up to eight steps, stopping to ask before anything that pays, deletes, sends
  or touches a credential screen.
- Work without any key for local commands: back, home, recents, scroll, open an app by name,
  tap a named control.
- Say the provider's one-line privacy statement before the first time anything leaves the
  phone, once, and never again.

**It will not:**

- See a canvas, a game or a secure window. It will say so.
- Work with the screen off, or in another app's private data.
- Run scheduled or background tasks, or listen continuously for a wake word.
- Use a screenshot by default. Screenshots are a fallback for an empty tree, and the thing
  that leaves the phone is text.
- Do anything on a rooted device or through `adb`, `uiautomator` or Shizuku. Those need a
  second machine, a pairing step that breaks on reboot, or root, and none of them is needed
  for what the accessibility service can already do.

## 6. Order of work

1. Kotlin app skeleton: manifest, accessibility service and config, the node-tree reader, the
   tree digest, the local commands. Unit-testable here only for the pure functions.
2. The three provider adapters in Kotlin, same shapes and same privacy lines.
3. The loop: validate, act, re-read, verify, stop after three repeats, speak the result.
4. Speech in and out, with the language settings and the missing-data paths.
5. The CI workflow, then the first APK, then his phone, then fix what breaks.

Step 5 is where the real work starts, and it needs his phone.
