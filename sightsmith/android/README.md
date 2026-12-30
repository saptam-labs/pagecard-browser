# Sightsmith for Android

The APK is built by GitHub Actions on this public repository. No Play account, no
signing secrets, no paid service: a debug build signs itself with a keystore the build
generates on the runner.

## What this build does today

A key, once. The first screen asks for one key and names where free ones come from:
Google AI Studio, NVIDIA, OpenRouter or Groq. The key is stored on the phone only and
is sent to that one provider and nowhere else. **Local commands run with no key at all.**

With a key, a spoken-or-typed request becomes a task: the app reads the screen, asks the
chosen provider for one step, checks the step, does it, reads the screen again and says
what actually changed.

What leaves the phone: the command, the app package you are in, a digest of the screen
and the labels of the controls on it. Not the window title, not what you typed into a
field, and never a screenshot. The key is sealed in the Android Keystore and is only
ever sent to the provider it belongs to. It stops after eight steps, stops if the same step runs three
times, and stops for a yes before anything that deletes, pays or sends.

Local commands, no model, no key:

- `open <app>` opens an installed app by its name
- `click <name>` or `tap <name>` taps a control by the words written on it
- `type <text>` fills the focused field
- `scroll down`, `scroll up`, `down 3`
- `press back`, `home`, `recents`
- `wait 2`

Every action is followed by a fresh read of the screen. The result says **Done** only
when the screen actually changed, and says so plainly when it did not.

Anything else needs the model. With no key set, the app says that in one line and stops.
It does not start a task it cannot finish.

Providers: Google AI Studio (Gemini), NVIDIA's developer API, and any OpenAI-compatible
endpoint. Same privacy line shown once per provider, before anything leaves the phone.
Budget: 100 model calls a day, and never more than one every four seconds.

Not built yet: voice in and voice out. Every answer is on screen; the microphone comes
next.

## Get the APK onto the phone

1. On the phone, open `github.com/saptam-labs/pagecard-browser/actions` in a browser.
   Sign in to GitHub if it asks.
2. Tap the newest green run of **android**.
3. Scroll to **Artifacts** and tap **sightsmith-debug-apk**. That downloads a zip.
4. Open the phone's File Manager, Downloads, tap the zip, then **Extract**.
5. Tap `app-debug.apk`, then **Install**. Android asks to allow installs from that app
   the first time; Play Protect warns that the app is unknown. Installing anyway is the
   expected step for a sideloaded app.

Artifacts are kept for 90 days, so download it while the run is recent.

## Two steps that decide whether it works at all

1. **Allow restricted settings.** Android 13 and later block accessibility for apps
   installed outside a store until you allow it once. Open Settings, Apps, Sightsmith,
   tap the three dots at the top right, then **Allow restricted settings**.
2. **Turn the service on.** Settings, Accessibility, Downloaded apps, Sightsmith, on.
   Android shows its warning that the app can view and control the screen. That warning
   is accurate.

## On a Redmi or any HyperOS phone, three more switches

HyperOS kills background services that the system does not expect:

- Settings, Apps, Sightsmith, Autostart: allow.
- Settings, Apps, Sightsmith, Battery saver: **No restrictions**.
- Open recents, long-press the Sightsmith card, and lock it.

Without these, the service disappears after a while and the app will say it cannot see
the screen. That message is true.

## Build it yourself

No Gradle wrapper is committed, so the workflow installs Gradle 8.9 on the runner.
Locally, with JDK 17 and the Android SDK:

```
cd sightsmith/android
gradle testDebugUnitTest assembleDebug
```

The APK lands at `app/build/outputs/apk/debug/app-debug.apk` and is under 1 MB, because
the app has no runtime dependencies at all: plain Android views, no AndroidX, no Compose.

## What it will never do

See `docs/ANDROID-PLAN.md` in the parent folder. The short version: it cannot read a
canvas, a game or a secure window, it does not act on banking, password or payment
screens, and it does not work with the screen off.
