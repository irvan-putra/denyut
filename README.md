# Denyut

An independent, open-source personal assistant you can inspect and change.
Every behavior lives in plain files: `behavior.json` for persona/model/skills,
`denyut/skills/` for what it can do. No hidden prompts.

First channel: a **DeltaChat bot** (its own chatmail account, reachable only
via its invite QR code). The core is transport-agnostic, so an Android app
or another channel can drive the same `Assistant` class later.

The roadmap is the [Roadmap](#roadmap): one line per item, each pointing at its issue.

## Android app

The signed Android test APK is published as a direct [GitHub release asset](https://github.com/irvan-putra/denyut/releases/download/v0.7.3/denyut-v0.7.3.apk) (`denyut-v0.7.3.apk`, for arm64 phones); see the [release page](https://github.com/irvan-putra/denyut/releases/tag/v0.7.3). Earlier releases were removed from the Releases page on 2026-11-29; their tags remain in git history. The app runs the DeltaChat bot on the phone: notes and reminders work offline with no model. Local-model loading is disabled in this build and has not been validated on real phones; there is no cloud fallback. Builds come from the manual `sign test apk` workflow, which tests without secrets before a separate minimal signing job.

## Layout

- `denyut/core.py` — message routing: commands, skills, model fallback,
  and an approval-boundary mechanism (skills ask yes/no before
  consequential actions)
- `denyut/behavior.py` + `behavior.json` — all tunable behavior
- `denyut/models.py` — model backends: none (default, free, offline),
  `echo` (testing), `openai-compatible` (llama.cpp server, OpenRouter,
  Groq, Mistral, ...). API key comes from the `DENYUT_API_KEY` environment
  variable, never from the repo or chat.
- `denyut/skills/notes.py` — persistent notes (/note, /notes, /done;
  archives instead of deleting)
- `denyut/skills/memory.py` — long-term facts (/remember, /memory,
  /forget; archived, sent to the model as context) and an optional,
  off-by-default daily journal searched with /recall
- `denyut/skills/reminders.py` — time-based reminders (/remind 45m ...;
  fires even when nobody is chatting, via a timer in the adapter)
- `denyut/deltachat_bot.py` — DeltaChat adapter (only DeltaChat-specific
  file)

## Related projects

- [Cabang](https://github.com/irvan-putra/cabang): a DeltaChat client that shows replies as indented, collapsible threads. A separate prototype under GPL-3.0-only; Denyut does not depend on it.

## Run the tests (no network, no account, no model needed)

    pip install pytest
    python -m pytest tests/

## Run the DeltaChat bot

Requires Python >= 3.11 (deltachat2 uses enum.StrEnum).

    pip install deltabot-cli
    python -m denyut.deltachat_bot init DCACCOUNT:https://nine.testrun.org/new
    python -m denyut.deltachat_bot config displayname "Denyut"
    python -m denyut.deltachat_bot link    # invite link / QR
    python -m denyut.deltachat_bot serve

Open the invite link in DeltaChat and chat. Commands: /help, /note,
/notes, /done, /remind, /reminders, /cancel, /remember, /memory,
/forget, /recall, /echo. Free-form messages
need a configured model backend.

## Model options (decide before any cost)

Chosen direction: the **local** option - a small Gemma-class model on the
phone, text-only first, no cloud fallback, with the model imported explicitly
and never bundled in the APK. Hosted options were passed over because of API
terms and subscription cost; see the research notes below.

Chosen model (2026-12-20): **Gemma 3 270M instruction-tuned**, the
`gemma3-270m-it-q8.litertlm` file from `litert-community/gemma-3-270m-it` on
the Hugging Face Hub, 304,005,120 bytes, revision `9d20932`. Its size and
SHA-256 are the ones the downloaded artifact had, measured in CI rather than
copied from a page, and the app refuses any file that does not match both. How
that works, and what was verified doing it, is in
[docs/model-delivery.md](docs/model-delivery.md).

What a 0.27B model can do: follow a short instruction, answer a plain question,
and keep a reply to a sentence or two. What it cannot do: hold a long
conversation, reason through several steps, or reliably follow a long checklist.
It was chosen as the smallest model this engine can load, so the load path could
be proved on a real device; the larger Gemma 4 E2B files are the same code path
when a phone that can hold 2.5 GB is the target. On an emulator with no GPU it
loaded in 2.7 s and answered a short question in 9.6 s; nothing has been measured
on a phone yet.

- **none** (default): commands + reminders, fully free.
- **local**: llama.cpp's OpenAI-compatible server on your own hardware.
  On a phone, only small quantized models (roughly 1B-3B parameters) are
  realistic, and speed depends heavily on the device.
- **hosted**: any OpenAI-compatible API. Some providers have offered free
  tiers; verify current terms at setup time. Set base_url/model in
  behavior.json and the key in DENYUT_API_KEY.

## Roadmap

Ideas from the [It review](https://vanipy.com/kaji/it/) (a pattern study of a source-available project, not a dependency), plus later additions with their own sources. Nothing here is built yet. Any implementation is written from scratch: It's license bars including its code in a product, so only the ideas are reused.

- **Late taps reopen the same conversation.** A tap on a page or reminder hours later should land in the original DeltaChat conversation with its context, even if the bot was idle or restarted. Tracked as [issue #1](https://github.com/irvan-putra/denyut/issues/1).
- **A page as the assistant's richer face.** For lists, forms and choices that chat handles badly, the bot could send a small page (for example a Daya recipe) and take its actions back as messages. Tracked as [issue #2](https://github.com/irvan-putra/denyut/issues/2).
- **A review page for a decision chat cannot settle.** One page per decision set, each option with its limits and non-goals, ticks kept on the person's own device and the review returned as text; the method is the [Kaji note](https://vanipy.com/kaji/human-review-pages/). Tracked as [issue #23](https://github.com/irvan-putra/denyut/issues/23).
- **A way to make money (idea).** Affiliate commission when the assistant suggests a product and the user buys through its link. Channel3 sells this as an API, and there are free-to-join alternatives (Shopee Affiliate and Involve Asia look likelier for Indonesia). See [Shopping APIs that pay commission](https://vanipy.com/kaji/channel3-and-alternatives/). Not tested. It would need to be optional, clearly labelled as paid, and fit a local model with no cloud fallback. Tracked as [issue #3](https://github.com/irvan-putra/denyut/issues/3).
- **Take payments through an agentic payment rail (idea).** The other half of making money: the assistant can suggest, but a small business talking to it still has to bill somewhere else. Piti (piti.id, by Layerbeat) sells that as infrastructure with an MCP server an assistant can call: create a payment link, read whether it was paid, never refund or change settings, and retry a create without charging twice. Merchant side only, needs a verified business, and every call needs the network, so it would be an optional, clearly labelled feature like the commission idea above. See [Piti: agentic payments for Indonesian businesses](https://vanipy.com/kaji/piti/). Vendor claims, not tested. Nothing built. Tracked as [issue #4](https://github.com/irvan-putra/denyut/issues/4).
- **Determinism over agent judgment for the repo itself (idea).** From Lauren Tan's "All Code Is Slop (Except Mine)" list ([post](https://x.com/poteto/status/2130046873268334977), [Kaji note](https://vanipy.com/kaji/software-factory/)): adopt the deterministic checks one at a time (type checks, lint, golden and property-based tests, CI gates, reproducible builds) so agent-built changes are governed by code the repo owns, and keep agent judgment, plus evals, for what the tools cannot decide. Nothing built. Tracked as [issue #5](https://github.com/irvan-putra/denyut/issues/5).
- **Reminder pill (idea).** When a reminder is due, carry it as an Android 16 Live Update (promoted ongoing notification): the reminder text as the status-bar chip and a Done action that replies into the original DeltaChat conversation, extending the late-tap idea above. It shows only while a reminder is actually due; below Android 16 it degrades to the normal notification. From the [Continue Reading pill](https://vanipy.com/kaji/continue-reading-pill/) note. Nothing built. Tracked as [issue #6](https://github.com/irvan-putra/denyut/issues/6).
- **Decision model for intent (idea).** Messages map to commands by hand-written rules today. A Jev-style decision model (text plus a schema of questions, typed answers with probabilities, no written-out reasoning) could return the intent instead. Local open weights in the Bespoke Nimble class fit the local-model-no-cloud-fallback rule; the hosted TypeSafe Jev API is the remote option if one ever returns. See [Jev and its alternatives](https://vanipy.com/kaji/jev-alternatives/). Nothing built. Tracked as [issue #7](https://github.com/irvan-putra/denyut/issues/7).
- **A polisher between the voice note and the local Gemma (idea).** The item above gives the bot ears: whisper.cpp transcribes a voice note. A transcript still carries the wrong names, which is what a small second model can fix. A roughly 270-million-parameter polisher, 237 MB at a 2-bit quantisation, corrects the transcript against a vocabulary file of the names actually used (streets, people, the projects this assistant is asked about), drops the "um, wait, actually", and resolves a spoken "scratch that"; the local Gemma then answers the clean sentence. The raw transcript stays visible beside the polished one, so a rewrite that changed the meaning is caught by the person. From the [on-device dictation note](https://vanipy.com/kaji/on-device-dictation/), where the app's own two-model pipeline is described. Unverified on the phone, and the polish weights are trained rather than published, under Gemma terms. Nothing built. Tracked as [issue #24](https://github.com/irvan-putra/denyut/issues/24).
- **Local image redaction before sharing (idea).** Before the bot forwards an image to a cloud model or stores it, a local pass could mask sensitive regions: solid fillRect masks on a canvas, re-encoded to a fresh PNG so no original bytes or metadata survive, with optional Tesseract OCR to suggest regions. The pattern is from Image Redactor, checked against its source on the [Image Redactor note](https://vanipy.com/kaji/image-redactor/). Nothing built. Tracked as [issue #8](https://github.com/irvan-putra/denyut/issues/8).
- **Gate agent shell commands before they run (idea).** AI coding agents build this repo and run shell commands in it. The OWASP Agent Control Standard defines a separate Guardian that allows, denies or changes an agent action before it runs, and its Claude Code adapter does this through the host's own hook config with no agent code changes. A small rules-only Guardian could refuse destructive commands (force pushes, deleting files outside the repo, printing secrets). Not tested: the page read the README and file list only and ran no Guardian, and the reference Guardian's default is fail-open, so deny on failure would have to be set. See the [Agent Control Standard note](https://vanipy.com/kaji/agent-control-standard/). Nothing built. Tracked as [issue #9](https://github.com/irvan-putra/denyut/issues/9).
- **Denyut-run agent watches (idea).** The standing background watches, today run as prompt-and-tools agents, could become prompt, harness and tools run by Denyut itself. Deferred from early December. Nothing built. Tracked as [issue #10](https://github.com/irvan-putra/denyut/issues/10).
- **A memory layer with a verbatim ledger (idea).** Notes are plain JSON and commands are hand-written rules, so recall is a scan. [Eling](https://vanipy.com/kaji/eling/), a local-first memory engine for coding agents, keeps every turn verbatim in SQLite with a timestamp and a hash, puts standing rules in one small file at the top of the prompt, recalls from full-text, vectors and an entity graph, consolidates while idle, and makes "forget" one transaction over the notes, the index and any derived summary. The design transfers; the binary does not: desktop releases only, no Android or arm64 Linux build, and its hooks are for coding agents, not chat apps. Apache-2.0 would allow reusing code with its notices, but its LICENSE is a modified Apache text, so read it first. Nothing built. Tracked as [issue #11](https://github.com/irvan-putra/denyut/issues/11).
- **Buffett prompt toolkit as a skill (idea).** [skills/buffett](https://vanipy.com/skills/buffett/) is an ordered way into hft.md's free collection of Warren Buffett's public writing as AI tools: a master prompt plus twelve single-job prompts, nine skills and eleven agents (127 items, the prompts under CC0), each linked to its official source, with the prompt text kept on the page so it still works if the source changes. As a Denyut skill it would put the master prompt in front of the local model as a fixed checklist (circle of competence, the moat, return on capital, price against an estimated range, what could go wrong) with each single-job prompt as its own command, all offline in behavior.json with no account and no cost. Unverified: the checklist is long and the page is a reading guide, not code, so a 1B-3B on-device model may not follow it. Nothing built. Tracked as [issue #12](https://github.com/irvan-putra/denyut/issues/12).
- **Quote the message a reply answers (idea).** Every message the bot sends is plain text with nothing quoted: the adapter sends `MessageData(text=reply)` and the reminder send does the same (`denyut/deltachat_bot.py`), and `android/app/src/main/python/android_bot.py` repeats both. In a busy conversation that leaves no way to tell which question a reply belongs to. Setting the outgoing message's quoted-message id to the incoming message's id (the JSON-RPC `quotedMessageId`) would show the question above the answer, the way a hand-written reply does in DeltaChat. Nothing built. Tracked as [issue #13](https://github.com/irvan-putra/denyut/issues/13).
- **Point at a message instead of describing it (idea).** The bot reads only a message's text: both adapters take `event.msg.text` and return early when it is empty (`denyut/deltachat_bot.py`, `android/app/src/main/python/android_bot.py`), and `Assistant.handle` takes a string (`denyut/core.py`). So a reply that quotes an earlier message arrives without the quote, and a photo, voice note or file sent with no caption is dropped. The pointer is already in the event: `event.msg` carries `quote`, `file`, `file_mime` and `view_type`, and a quote of the `MessageQuoteWithMessage` shape has a `message_id` that `rpc.get_message` resolves to the whole original message, with `download_full_message` fetching an attachment that arrived as a pre-message. Doing it would mean handing the core a request instead of a string, following a chain by resolving each quoted id in turn, and handling the other quote shape, `MessageQuoteJustText`, which carries no id and so is a description again. Two limits are DeltaChat's, not the code's: a quote names a whole message, so "the second line of that note" stays a description, and an image can be pointed at but not read, because the model backends take text only and the no-cloud-fallback rule keeps any reader on the device. [Pointing at things](https://vanipy.com/kaji/pointing-at-things/) is the argument: a reference to a thing beats a description of it. It is the incoming half of the quoting item above. Nothing built. Tracked as [issue #14](https://github.com/irvan-putra/denyut/issues/14).
- **Explain until clear, and keep the restatement (idea).** A mode where the bot does not stop at an answer. When it explains something, it asks the user to restate it and keeps asking about the vague parts until the restatement holds. When the user is the one teaching, it asks questions until it can restate the material in its own words, instead of quoting them back. Either way the restatement is written as a note (`/note`) with the conversation it came from, so what survives is the settled version rather than the chat. What it needs: a skill beside `denyut/skills/notes.py` that holds the loop and a turn budget, a rule that a gap becomes a question and never a filled-in guess, and a saved note whose text is the restatement. Limits: with no model configured the loop is rule-only, so its questions are canned ("which part is vague?"); a small on-device model can restate confidently and wrongly, which is worse than asking; and the note is the only durable output. From [Teach-back](https://vanipy.com/kaji/teach-back/). Nothing built. Tracked as [issue #15](https://github.com/irvan-putra/denyut/issues/15).
- **First full APK release (planned).** A proper release beyond the signed test APK. Not released yet. Tracked as [issue #16](https://github.com/irvan-putra/denyut/issues/16).
- **A factory-shaped behavior tree (idea).** Behavior is one `behavior.json` plus `denyut/skills/`, all plain files. The [Open Factory Spec](https://vanipy.com/kaji/open-factory-spec/) is the same idea at team scale: a versioned tree of workers, stages, gates and skills, where a human gate pauses until a typed answer arrives and skills can be scoped to one worker instead of all of them. What transfers is the layout and the gate vocabulary, not the runtime: its runners, harnesses and benchmarks assume cloud sandboxes, and Denyut runs on one phone with a local model and no cloud fallback. Unverified: whether a tree is easier to review than one file at Denyut's size (about a dozen skills), and whether splitting behavior across directories makes the no-hidden-prompts promise harder to keep, not easier. Nothing built. Tracked as [issue #17](https://github.com/irvan-putra/denyut/issues/17).
- **A harness that decides less, and why it does not fit here (idea).** [Freehand](https://vanipy.com/kaji/freehand/) is Microsoft's December 2026 agent harness: one shell, a prompt of about 200 words, a conversation file the model may edit, and a meter it reads after every turn. Its paper reports that stripping a harness back this far beats the harnesses the model makers ship with their own models, and that the order reverses on smaller ones, where the presets win by 5 to 7 points. Denyut is that second case by design: a phone, a 1B-3B local model, no shell, and behavior in hand-written rules. So the design does not transfer, and the reason is worth writing down so the question does not come back every few months. What does transfer, in order of confidence: the meter, in the small form of telling the model how much of its context is left, though that needs a token count from the backend and a 1B-3B model may not act on the number; the split between boundaries the host keeps (permissions, budgets) and decisions the model makes, which is the clean way to argue about Denyut's approval boundary; and the habit of recording which preset is covering for which weakness, so a rule can be retired when the model changes rather than inherited. What does not transfer: running with no approval step (Freehand asks nothing before a command, and Denyut's explicit yes/no stays), a shell (there is nothing for it to attach to on a phone), and memory as a file the model edits, which needs a model that can edit JSON in its own context. Denyut trims the conversation at a fixed 20 messages today (`del history[:-20]` in `denyut/core.py`), which is exactly the fixed threshold Freehand argues against; replacing it with something the model decides is only worth trying if the model gets stronger, and not before. Nothing built. Tracked as [issue #21](https://github.com/irvan-putra/denyut/issues/21).

- **Eyes and ears for the assistant (idea).** The bot reads text only: both adapters take `event.msg.text` and return early when a message has no text, and the model backends take a system prompt, a history and a user string, so a voice note or a photo with no caption is dropped. Four routes to sight and three to hearing, with what each costs and where it breaks on a phone: the accessibility tree and OCR need no model at all, whisper.cpp tiny or base transcribes a voice note in about 273 or 388 MB, YAMNet names a sound, Android's own text to speech talks back, and a small vision model is the last and least reliable. The manifest asks for no microphone and no camera today, and the two routes Android looks like it gives away (Gemini Nano image description and speech recognition) are a device list that a Galaxy A24 is not on. See [Blind and deaf](https://vanipy.com/kaji/sight-and-hearing/). Nothing built. Tracked as [issue #18](https://github.com/irvan-putra/denyut/issues/18).

- **An assistant trusted with a budget (idea).** The bot is trusted with text and nothing else today, and the buying side is the next trust step: what it may spend, what it must ask about, what it records, and what a person reviews afterwards rather than before. The queue is the thing being removed, so a mandate per budget period (a ceiling, named merchants, categories, a window) would let routine purchases inside it run unattended, and the exceptions (a new merchant, a price over the ceiling, an unusual category) come back as one question instead of every purchase coming back as a question. From [Readable, not purchasable](https://vanipy.com/kaji/htmx-and-webmcp/), where the mandate is set out as the thing that actually bounds an agent. The one rule it must keep: no card number or reusable credential in the message history, which rules out the obvious implementation. Nothing built. Tracked as [issue #19](https://github.com/irvan-putra/denyut/issues/19).

- **A step cap and a done-check before the assistant takes more than one step (idea).** The bot answers with one model call per message and holds no tools (`Assistant.handle` calls `backend.complete` once), so the loop failures in [A coding agent that keeps analyzing](https://vanipy.com/kaji/agent-overthinking/) cannot happen yet: there is no second step to circle in. What can happen is the model circling inside a single reply, bounded today only by `max_tokens` (512 in `behavior.json`). The note separates one complaint into the failures the research names (reasoning over what it already read, acting without taking in the last result, plan-compact-plan cycles after a compaction, repeating a call that returns the same thing, not stopping when the environment makes the task impossible) and puts the levers in order: cap the run, give it something that returns pass or fail, split the task until you can name that check, keep the instruction file short. The first two are what this item is for, because the first skill that lets the model take more than one step is where they have to exist: the teach-back loop (#15) already asks for a turn budget, and Denyut-run watches (#10) would let the bot act and then act again. What does not transfer: effort settings and hooks, since there is no harness on the phone to set them in, and the escalation tool, which has nothing to escalate to until the bot can act outside its own store, so the only escalation here is a question to the person. Unverified: whether a 1B-3B on-device model circles inside one reply at all, since the note's numbers come from frontier models. Nothing built. Tracked as [issue #20](https://github.com/irvan-putra/denyut/issues/20).
- **On-device adapters that fit in one battery charge (idea).** A local model could adapt to its owner instead of one model serving everyone: an iPhone 17 Pro fine-tunes a 3B-parameter model to a typical user within one battery charge, the resulting adapters match server-trained ones, and sustained training halves the phone's throughput, so the cost is energy and heat rather than capability. The open question is the one the note frames, whether per-person training is worth it at a billion people, which is a serving and storage problem plus a question about training on what is theirs. Denyut's no-cloud-fallback rule makes this the only route to personalisation that keeps the data on the phone, and the models Denyut targets are smaller than the 3B measured. From [Outside the model, then inside the weights](https://vanipy.com/kaji/into-the-weights/). Unverified on the Android phones Denyut targets, since the measurement is an iPhone 17 Pro. Nothing built. Tracked as [issue #29](https://github.com/irvan-putra/denyut/issues/29).

- **A photo becomes a 3D object the person can turn (idea).** The bot reads text only today, so a photo with no caption is dropped ([#14](https://github.com/irvan-putra/denyut/issues/14), [#18](https://github.com/irvan-putra/denyut/issues/18)). If it ever reads a photo, the next thing a person asks for is that object in 3D. [FLiTo](https://vanipy.com/kaji/flito/) is the fast current answer: Apple's one-step image-to-3D model, one 518 x 518 photo to 3D Gaussians in 3.2 s on an M5 Max MacBook, with a mesh from the same run. It does not fit the phone and cannot: a 4.1 GB checkpoint, a Mac with Apple silicon or an NVIDIA GPU, no Android build, and a research-only licence, against an 8 GB Galaxy A24 with no cloud fallback. What could fit the no-cloud rule is a split rather than a port: the phone keeps the photo and the conversation, a helper machine on the same network runs FLiTo, and the phone gets back a splat it can show. Unverified: whether a phone can render a few hundred thousand Gaussians interactively at all, which decides whether the split is worth building. Nothing built. Tracked as [issue #22](https://github.com/irvan-putra/denyut/issues/22).

- **A stable refusal code the model can act on, with a vocabulary file beside it (idea).** `Assistant.handle` returns a sentence and nothing else (`denyut/core.py:89`), so a refusal is distinguishable only by matching prose: the unknown-command line (`denyut/core.py:125`), the yes/no prompt (`denyut/core.py:102`), the no-model notice (`denyut/core.py:128`). Contract, the language Charlie Cheever built for agents, makes error messages the product instead: a stable ID per failure, JSON where it helps, and `contract vocab <name>` to look one up. The same shape here is one code per refusal carried beside the text, written into the history as a stable token, plus `denyut/vocab.json` next to `behavior.json` holding the meaning and the fix for each code, so it stays part of the behavior a person can read. A 1B-3B model then gets the same short instruction every time rather than a paragraph to re-read, and the person still reads a sentence. The compile-time half has a small analogue worth taking in the same pass: `behavior.json` loads with a bare `json.load` (`denyut/behavior.py:16`), so a malformed file surfaces as a traceback rather than a coded failure naming the field. What does not transfer: the compiler, a language agents write rather than people, and the premise that nobody reads the output, since the approval question is the one string here a person must be able to read. See [Exact and Contract](https://vanipy.com/kaji/exact-contract/). Nothing built. Tracked as [issue #25](https://github.com/irvan-putra/denyut/issues/25).

- **A pooled free-model route for demos only (idea).** Irvan's call: good enough here at least as a demo, not as the shipping path. One line in `behavior.json` naming an OpenAI-compatible base URL would give free-form answers on a device where no local model is installed, with no account and no key. Two ways to point it: the keyless one, `pip install freellmpool`, whose keyless routes answer from OVHcloud, Kilo Gateway or LLM7 with nothing signed up, which is the fewest steps to a working call; or a self-hosted freellmapi, 87 providers behind one `/v1` and MIT, which needs one free key per provider pasted in once. The keyless route wins on steps and loses on permanence, since it is donated GPU with no published limit. What the demo does not show: privacy (the message leaves the phone for an anonymous endpoint), reliability, or anything about shipping, since every user would need their own router and keys. It also breaks this repo's own rule, so it would have to be opt-in, labelled in the reply as remote, and always lose to a local model when one is configured. See [FreeLLMAPI and the alternatives](https://vanipy.com/kaji/freellmapi/). Nothing built. Tracked as [issue #27](https://github.com/irvan-putra/denyut/issues/27).

- All of these keep the existing rules: accepted contacts only, explicit yes/no for consequential actions, no new account or cost without his approval.

## Security notes

- No secrets in the repo; the model API key is an environment variable.
- The bot accepts messages only from DeltaChat contacts it has accepted
  (invite-link model), and stores data locally as plain JSON.
- Store paths and the behavior file are owner-controlled local config;
  skill store filenames come from behavior.json.
- Consequential actions go through an explicit yes/no confirmation in
  core (see Confirm in denyut/core.py).

## License

Denyut's own code is MIT (see LICENSE). The bundled DeltaChat core stays MPL-2.0 - its notices and corresponding-source links live in NOTICE.

## Research notes

- [Mermaid diagrams inside GitHub pull requests](docs/research/github-pr-mermaid-diagrams.md) - inline diagrams, preservation of existing PR text, and the difference between authenticated readback and visual verification.

- [Android emulator in GitHub Actions: documented setup facts](docs/research/android-emulator-in-github-actions-setup-facts.md) - documentation-only notes on runner acceleration and emulator setup; nothing was run for this note.
- [AOSP iptables: how interface negation prints](docs/research/aosp-iptables-listing-format-for-firewall-checks.md) - source reading at one AOSP tag; no device test or shipped-variant claim.

- [Android background bot constraints](docs/research/android-background-bot-constraints.md) - official Android documentation notes on executable loading, foreground-service time limits and background starts; no device test or service-type choice claimed.
- [Cloud options for Android testing](docs/research/cloud-android-test-options.md) - dated public prices and limits checked 2026-11-16; not quotes or reservations.
- [Small local model and low-cost provider options](docs/research/small-local-model-options.md) - source notes on a local model candidate, a llama.cpp route, and provider-side cost controls; no phone performance claims.
- [Denyut hosting cost estimate](docs/research/hosting-cost-estimate.md) - bounded single-user hosting prices, dated sources, and open tax/traffic/performance questions; no rental made.
- [Gemma and AI Studio hosted-access supplement](docs/research/gemma-hosted-access-supplement.md) - current API, subscription-credit and privacy constraints; no account, billing, model download or integration tested.
- [Local Gemma bridge checkpoint](docs/research/local-gemma-bridge-checkpoint.md) - preparatory code/build evidence, independent review findings and remaining activation gates; no weights or inference proven.
- [Existing Delta Chat LLM bots and design options](docs/design-review-existing-work-and-options.md) - excerpt-based leads only (repos not read directly), four decision cards with Central Logs not proposed, and unchanged open gaps; no code, dependency, model or account change.
- [Always-on bot patterns mapped to Denyut](docs/research/always-on-bot-patterns.md) - what a public talk's ideas (memory files, daily log, dreaming, wake-ups, permissions) mean for Denyut; offline memory commands built, dreaming and event wake-ups not built, no new account, service or cost.

---

Built with AI assistance (Instinct and others). Not everything has been reviewed by Irvan.
