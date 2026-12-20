# How Denyut gets a model

The app imports a model file the user already has. It never downloads one. This document is about
where that file comes from, how its size and hash are established, and what happens when it cannot
be fetched. Everything marked verified below was checked against the Hub while writing this, on
2026-12-20; anything not marked is an assumption and says so.

## Why the Hub and not git

A model is 0.3-3.5 GB. Git is the wrong place for it: a release asset on GitHub caps at 2 GB, and a
repository that carries the weights cannot be cloned cheaply. The Hub hosts the artifact, and the
repository carries only its address and its measurements.

## The URL for a file

    https://huggingface.co/<owner>/<repo>/resolve/<revision>/<path>

For the artifact this app was written against:

    https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm

Verified: that URL answers `302` to a CDN, and the CDN answers `200` with `content-length` and
`accept-ranges: bytes`. `main` is not a pin. A build that must be reproducible uses the repository
commit SHA as `<revision>`, which is what the CI job should record once a model is chosen.

## Establishing the size and the hash

Never copy either from a page. Both come from the Hub's own metadata, and both are then confirmed
by measuring the file that was actually downloaded.

    https://huggingface.co/api/models/<owner>/<repo>/tree/<revision>?recursive=true

Verified: for a public repository the response gives each file's `size`, and for an LFS file its
`lfs.oid`, which is the file's SHA-256. For `gemma-4-E2B-it.litertlm` the metadata says
`size: 2481831936` and `lfs.oid: 3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415`.

Verified: the same request against a gated repository returns the `size` but masks the `lfs.oid`
with asterisks, so the hash of a gated file can only be established after access is granted.

So the rule is: metadata gives the expected numbers, the download gives the actual ones, and the two
must agree before the app is allowed to use the file. A hash that was never compared with a
downloaded file is a guess, which is exactly what this app shipped with.

## Downloading, and what happens when it stops

Verified: the file server supports byte ranges (`accept-ranges: bytes`, and a `Range: bytes=0-99`
request answers `206` with 100 bytes). A download that is interrupted can therefore be resumed
rather than restarted, and `curl -C -` does it without extra work.

What the CI job does today: downloads to `<file>.part`, renames only after the transfer completes,
then hashes what is on disk and passes that size and hash to the test. A partial file never reaches
the app, and a file whose hash disagrees with the metadata is refused.

Unverified: how the CDN behaves for a very large file over a long connection, and whether anonymous
downloads are rate-limited under repeated CI use. A token would remove both questions.

## Tokens

Verified: a public repository needs no token. `litert-community/gemma-4-E2B-it-litert-lm` is public
and Apache-2.0, and its file downloads anonymously.

Verified: a gated repository needs one. `litert-community/gemma-3-270m-it` is gated (`license:
gemma`, `gated: auto`) and its resolve URL answers `401`: "Access to model
litert-community/gemma-3-270m-it is restricted. You must have access to it and be authenticated to
access it." Access means an account, accepting the licence on the Hub, and then a token.

The app never holds a token and never downloads: it imports a file the user chose. Only CI holds a
token, as a repository secret, and only for a gated artifact.

## When a download cannot proceed

Three cases, and what the app should say about each:

- Gated and no access: the user sees the Hub's own message when they try to fetch the file, before
  the app is involved. The app's import then fails on the size check, and says the file is not the
  model it expects.
- Interrupted: the file on disk is short, so the size check refuses it. The app's message is
  "Import failed; previous file kept. Check file and space." - which is accurate but does not say
  "your download is incomplete". It should.
- Wrong model: size or hash disagree. The app says the same thing today. It should name which check
  failed, since the user's next step differs.

## What is still open

- The app's own constants (2,588,147,712 bytes and its SHA-256) match no file in the repository they
  cite, at the current revision or at three earlier ones. They were copied from metadata and never
  compared with a download. They must be replaced with the numbers of a chosen artifact, and a check
  in CI must re-read the metadata and fail if they drift.
- No model has been loaded on a device by this app. `android/app/src/androidTest/.../ModelLoadTest`
  is ready to prove it as soon as a model is chosen: it takes the file, its size and its hash from
  the job, loads it through the real engine, asks one question and asserts an answer.
