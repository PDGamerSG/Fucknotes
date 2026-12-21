# Documents, desktop editing and speed

## Status

Asked for by the owner on 2026-12-22, who wants it built without further questions. This file is the
contract between the pieces that are built in parallel.

## Goal

1. A new kind of note, **Document**: a paginated, Word-like page with styles, fonts, lists, tables,
   pictures, headers and footers, find and replace, and Word and PDF files in and out. The same on
   the tablet, the phone, the Mac and Windows, and synced between them.
2. The desktop app stops being view-only. Everything the tablet can do to a note can be done there:
   write and erase ink, pages, papers, pictures, typed notes, checklists, folders, tags, trash.
3. The desktop app looks and feels like a finished Mac and Windows app.
4. The tablet app gets measurably faster. Every claim comes with a before and an after.

## Choices

- **One engine, drawn by us.** A web editor inside a WebView would bring features for free, but costs
  about 200 MB on desktop, starts slowly, and lays pages out differently on each device. A stack of
  text fields cannot select across paragraphs. So the document is laid out and drawn by shared Compose
  code: the same line breaks and pages everywhere.
- **`:document`** is plain JVM code: the format (`RichDocument`), pure edit operations, Word files.
- **`document-ui/src`** is a source folder compiled into both apps, not a multiplatform module. The
  `androidx.compose` packages have the same names on both sides, so this needs no `expect`/`actual`,
  no Android library plugin and no change of Compose version. Platform differences go through
  `DocumentHost`.
- **`document-ui/fonts`** holds the open-licensed fonts both apps ship, so pages match.
- The toolbar and the page meet only in `DocumentController` and `DocumentCommand`.

## Storage and sync

- A document is a note of type `DOCUMENT`. `NoteDoc.documentJson` (and the Room column of the same
  name) holds the `RichDocument`; `body` holds its plain words, for search and the shelf.
- `documentJson` is left out of the JSON while blank, so no other note's hash changes. A test pins this.
- A revision holding a document says format 2; builds before this one answer "Update to open it"
  instead of flattening it. Everything else still says format 1.
- Pictures are named by SHA-256 in the document and listed in the note's `media` with no page index.
  A picture that is removed keeps its media until the editor closes, so undo can bring it back.
- Two devices that both changed a document make two notes, as with every other note.
- The desktop writes through the same `SyncEngine` with `canWrite = true`. `FileLocalStore` keeps the
  dirty stamp apart from the synced one, reports edits through `changes()`, reports a note with unsaved
  writing as busy, and records the user's own deletions.

## Ink on the desktop

`CodedInk` gains an encoder whose output `androidx.ink` reads back exactly (checked against the real
library in the desktop tests, which run it on the JVM). Strokes the desktop did not touch are written
back byte for byte. Tablet strokes keep their tool, colour, size and shape tags.

## Speed

Measured on the owner's Xiaomi with a side-by-side build (`applicationIdSuffix ".bench"`) that never
touches the owner's notes: cold start, opening a large notebook, shelf and page scrolling, ink latency,
typing. The report gives numbers for each, including any that did not improve.

## Not in this round

Tracked changes, live co-editing in one document, mail merge, charts and SmartArt, an iPhone app.
