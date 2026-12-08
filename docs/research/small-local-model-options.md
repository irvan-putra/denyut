# Small local model options: Denyut's note

Status: the generic facts (Qwen3-1.7B-GGUF, the llama.cpp server route, Groq and OpenRouter cost controls) moved to Kaji's models page on 8 Dec 2026: [Models so far](https://vanipy.com/kaji/models/) ([source note](https://github.com/irvan-putra/kaji/blob/main/docs/models-so-far.md)). Facts were checked 16 Nov 2026; no speed or memory measurements were made on any phone. This file keeps Denyut's design idea and test list.

## Design idea (Denyut's proposal), unchanged

A setting with three modes (none, local, remote) and a visible fallback from local to remote only through routes that are verified free or hard-capped, with the active backend always shown. The remote mode is opt-in and off by default: prompts are never sent to a remote provider until the user explicitly turns it on, and a local failure must not silently send the prompt remotely; it shows an error and offers the choice.

## Tests still needed, unchanged

Load time, tokens per second and resident memory of the model on a mid-range phone; behavior when memory is low; whether the engine can run inside an app.
