# Consent and licence agreement (template)

> **Status: TEMPLATE. Not legal advice.** Every `[ ]` and `[TO FILL]` must be completed by the owner, and the final wording must be reviewed by a qualified lawyer before any speaker signs. Do not use this template for recordings that are already in hand unless the review is complete.

Form version: `[TO FILL e.g. v0.1-draft]`
Speaker code (from `speaker_metadata_template.json`): `[TO FILL e.g. SPK001]`

## 1. Parties

- **Project owner (recipient):** `[TO FILL: name or organisation, contact address]`
- **Speaker (the person recording):** `[TO FILL: full legal name, kept in private records only]`
- **Date:** `[TO FILL]`

## 2. What the speaker records

- Short, medium and long Egyptian Arabic sentences, questions, conversation lines and commands, read aloud from the prompt list supplied to the speaker.
- The speaker reads only the sentences given to them. They are not asked to improvise, and no other content is requested.
- Audio is recorded on the speaker's own device or in the studio named in section 7.

## 3. Purpose

The recordings may be used only to:

- [ ] build and evaluate the Egyptian Arabic voice (Dahrooga) inside the owner's app, and
- [ ] check the voice quality of the app against human reference samples.

The recordings will not be used for any other product, advertisement, third-party sale or public dataset unless the speaker signs a separate agreement.

## 4. Voice and synthetic output

- [ ] The speaker understands that the recordings may train a model that produces a synthetic voice.
- [ ] The speaker understands that a synthetic voice is not their own recording and will not be labelled as their voice unless they agree in writing.
- [ ] Voice cloning of this speaker's identity is **not** permitted under this agreement. `[TO FILL: owner confirms or changes]`

## 5. Licence granted to the owner

- Licence type: `[TO FILL: e.g. a named open licence, or a private licence. Must not be left unknown.]`
- Whether the recordings may be published: `[TO FILL: yes / no / only derived aggregate scores]`
- Whether the recordings may be shared with third parties: `[TO FILL]`

## 6. Privacy and storage

- Raw recordings and this form are stored in **private storage only**, and are **not** pushed to the public source repository.
- Only the opaque speaker code appears in any repository file.
- Access is limited to: `[TO FILL: names or roles]`.
- Storage location: `[TO FILL: e.g. an encrypted private bucket or an offline drive]`.

## 7. Recording conditions

- Microphone, room and distance as set out in `recording_instructions.md`.
- Sessions are recorded in a quiet room. No other person should speak during a take.

## 8. Withdrawal and deletion

- The speaker may withdraw consent at any time by writing to `[TO FILL: contact]`.
- After withdrawal, the owner will stop using the recordings for any new training run, delete the raw files and the related metadata rows, and record the date of withdrawal in `speaker_metadata.json` (`consent_withdrawn: true`).
- Models already trained before withdrawal: `[TO FILL: owner states how this is handled, and legal reviews it]`.

## 9. Payment

`[TO FILL: none, or the agreed amount]`

## 10. Governing law and disputes

`[TO FILL: governing law and forum, set by the lawyer]`

## 11. Signatures

| Role | Name | Signature | Date |
|---|---|---|---|
| Speaker | | | |
| Owner / recipient | | | |
| Witness (if required) | | | |

## 12. Checklist before a recording counts as eligible

A recording may be used for training only when **all** of the following are true:

- [ ] This form is signed and dated by the speaker, and the version matches.
- [ ] The licence field in `speaker_metadata.json` is filled and is not `unknown`.
- [ ] The transcript has been checked by a native speaker against the audio, and the row says `transcript_verified = yes`.
- [ ] The audio passes the validator (`tools/egyptian_tts/dataset_wav.py`) with verdict `pass`.
- [ ] The row says `source_type = human_recording`. Synthetic model output is never eligible.
