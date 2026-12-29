# Adding a provider

A provider is one class with one method. Three ship in `sightsmith.py`: `gemini`, `openai`
(any OpenAI-compatible endpoint) and `anthropic`.

## The interface

```python
class Provider:
    name = "example"                 # what `config --provider` accepts
    privacy = "One sentence on what this provider's terms say about submitted content."
    privacy_source = "https://..."   # optional, printed after the line
    default_model = "some-model"     # used when no model is configured
    key_env = "EXAMPLE_API_KEY"      # read when no key is in the config

    def __init__(self, settings, budget=None, opener=None, show_payload=False, sleep=time.sleep):
        ...

    def check(self):
        """Raise ProviderError with a sentence a person can act on."""

    def complete(self, system, prompt, image_png=None):
        """Return the model's reply as text. Raise ProviderError on failure."""
```

`Provider.post(url, payload, headers)` handles the HTTP: JSON in, JSON out, bounded retries
on 429 and 5xx with the provider's own retry hint when it gives one, and errors turned into
`ProviderError` carrying the provider's message.

## The four steps

1. Subclass `Provider` in `sightsmith.py`, set `name`, `privacy`, `default_model` and
   `key_env`.
2. Implement `complete()`. Send the image if you get one, and return the text of the reply.
3. Add it to `PROVIDERS = {...}` at the bottom of the provider section.
4. Add a test in `tests.py` using `FakeTransport`, the way the three existing adapters are
   tested. Assert the request shape and the parsing, not the network.

## Rules that matter

- **One privacy line, and it is a fact about that provider, not an opinion.** If you cannot
  say what its terms say about submitted content, say that instead of guessing.
- **Never send the screen when `complete()` was called without an image.** The caller decides
  that, through `frame_sendable()` and the `send_screen` setting.
- **Raise `ProviderError` with the provider's own words.** A rate limit that arrives inside a
  successful-looking response is the failure that made one clone unusable; parse the body
  instead of printing "error".
- **Keep `check()` cheap.** It runs in `doctor` and `providers --check`, and it must not spend
  a call.
