# How fast the Android app is, and how that is measured

Every number here says where it came from. **Nothing below was measured on the owner's tablet**: the
tablet refuses installs over USB until its owner allows them. All timings are from an emulator on a
busy Mac, so compare the two columns with each other and do not read either as the speed of the app
in the hand. "Not shown" means the difference is smaller than the spread, not that there is none.

## Method

- **Build.** `./gradlew :app:assembleBench` makes `com.example.fucknotes.bench`: the release code
  with R8, profileable, signed with the debug key. Its name and its providers are its own, so it sits
  beside the real app and cannot see its notes.
- **Data.** Generated from a fixed seed, by code that exists only in that build: 3,009 notes in 40
  folders, notebooks of 40 to 25,000 strokes, a 100,000 character text, a checklist of 1,000 items
  and a document of 2,000 paragraphs (147 pages).
- **Input.** `tools-bench/driver` injects real touches, pen samples and keys, and Android delivers
  them only to the bench app.
- **Time.** The app names a few moments (page visible, all ink ready, save begins and ends). A time
  ends when the frame containing that moment has been drawn, taken from the system's frame metrics.
- **Work.** Time on a shared machine also measures the other programs, so processor time, the drawing
  thread's processor time and bytes allocated are recorded beside it.
- **Two builds in turns.** `tools-bench/compare.py` measures before, after, before, after. A change
  counts as shown only when every round after is better (or worse) than every round before.
- Bytes written are listed for saves only. On the emulator the graphics driver writes page pictures
  through a pipe that is counted as well, which hides what an opening really writes.

```
tools-bench/bench.py --serial SERIAL --apk before.apk --seed --compile verify --only none
tools-bench/compare.py --serial SERIAL --before before.apk --after after.apk --rounds 3 \
    --dir build/compare -- --quick --compile speed-profile
tools-bench/bench.py --serial SERIAL --uninstall
```

On a real device the script stops if someone used the screen in the last two minutes, or if another
app comes to the front, and it puts back what was in front.

## Results, 2026-12-22

Emulator (`pixel_tablet`, Android 15, 2560x1600, 60 Hz, 4 cores) on a shared Mac whose load was 3 to 30
during these runs. Before is `feat/device-sync` at 57be612 with only the measuring code added. Three
rounds each, both builds compiled with their own profiles. Medians, with the lowest and highest round.
The rows on saving and erasing were measured again after the last change to saving; the others come
from the build just before it, which differs only in one SQL statement of the save.

### Faster

| | Before | After | Change |
|---|---|---|---|
| 25,000 strokes, all ink ready, after a restart | 2,663 ms (2,602-2,871) | 621 ms (556-675) | -77% |
| 25,000 strokes, all ink ready, first opening ever | 2,445 ms (2,418-2,527) | 585 ms (513-610) | -76% |
| 25,000 strokes, page visible, first opening ever | 1,058 ms (1,035-1,077) | 585 ms (513-610) | -45% |
| ... processor time to ready, after a restart | 8,541 ms | 1,568 ms | -82% |
| ... allocated to ready, after a restart | 1,132 MB | 53 MB | -95% |
| ... memory of the app with it open | 400 MB (399-401) | 181 MB (179-182) | -55% |
| 5,000 strokes, all ink ready, after a restart | 690 ms (680-701) | 204 ms (186-207) | -70% |
| 40 strokes, all ink ready, after a restart | 161 ms (154-180) | 117 ms (94-134) | -27% |
| Checklist of 1,000, after a restart | 1,006 ms (943-1,053) | 117 ms (113-141) | -88% |
| ... longest frozen frame | 1,034 ms | 51 ms | -95% |
| Text of 100,000 characters, after a restart | 179 ms (170-186) | 159 ms (155-169) | -11% |
| Save after writing in 25,000 strokes | 295 ms (291-296) | 138 ms (133-139) | -53% |
| ... processor time | 472 ms | 234 ms | -51% |
| Save after writing in 1,000 strokes | 10.8 ms (10.4-13.0) | 5.9 ms (5.9-6.5) | -45% |
| Bytes written when only words of a 25,000 stroke note change | 25 to 38 MB | under 0.1 MB | |
| Erasing across ink, processor time | 411 ms (354-445) | 290 ms (285-292) | -29% |
| Search query, 3,009 notes | 15.6 ms (15.0-15.8) | 10.8 ms (9.8-11.9) | -31% |
| Cold start, from first frame to all covers | 447 ms (435-454) | 398 ms (384-399) | -11% |
| Cold start, processor time | 701 ms (699-714) | 530 ms (516-545) | -24% |

### No improvement shown

| | Before | After |
|---|---|---|
| Cold start, first frame | 258 ms (241-302) | 267 ms (245-274) |
| Cold start, shelf complete | 356 ms (336-395) | 327 ms (317-344) |
| Warm start | 62 ms (60-67) | 64 ms (53-66) |
| Hot start | 75 ms (69-84) | 70 ms (64-82) |
| 25,000 strokes, page visible, after a restart | 196 ms (181-228) | 209 ms (172-253) |
| 25,000 strokes, opened again in the same session | 201 ms (185-230) | 227 ms (211-243) |
| Pen sample to painted ink, 1,000 strokes | 4.8 ms (4.3-4.9) | 4.5 ms (4.0-5.9) |
| Lifting the pen, drawing thread, 25,000 strokes | 3.0 ms (2.4-3.3) | 3.2 ms (2.5-3.4) |
| Switching tabs, 5,000 and 25,000 strokes | 167 ms (164-200) | 167 ms (163-230) |
| Opening the 147 page document, after a restart | 148 ms (144-194) | 147 ms (134-158) |
| Key to screen in the document | 30.8 ms (29.4-31.4) | 31.3 ms (29.8-32.6) |
| Key to screen in a short text | 29.8 ms (28.8-32.9) | 31.0 ms (30.5-31.6) |
| Frame time while typing in 100,000 characters | 101 ms (101-101) | 100 ms (84-117) |
| Search, typed letter to results | 235 ms (226-235) | 224 ms (224-225), 4% less |
| Bytes written by a save with new ink, 25,000 strokes | 37.8 MB | 37.4 MB |

Frame times when scrolling the shelf and when moving and pinching pages of 5,000 and 25,000 strokes
did not change: median 17 to 22 ms from start to screen, before and after, with 1 to 2% of frames late in
a typical round and up to 9% in the worst, on either side. The drawing thread needs about 1 ms for such
a frame, so what remains is the graphics side of the emulator.

### Worse

- The app is 0.2 MB larger (23.8 MB), for the profiles.
- 25,000 strokes: pen sample to painted ink 4.1 to 4.3 ms. Nothing on that path was changed.
- 40 strokes, opened again in the same session: 100 to 106 ms.

With three rounds a side, about one unchanged measure in ten falls clearly on one side by chance.
Small differences that count as shown, in either direction, should be read with that in mind.

### Still to do on the tablet

One short run of both builds with the commands above. Frame times, pen latency and start times in
particular cannot be judged from an emulator.

## What changed

- **Stored ink opens without its outlines.** Building the drawn outline of each stroke took most of an
  opening, for pages nobody had looked at. It is now built when a stroke is first drawn or touched;
  the pages around the reading position are prepared right after loading. "Ready" therefore means
  that all ink is loaded and safe to edit and save, not that every far page is already outlined.
- **Reading a stroke reuses its buffers.** Ink's decoder makes a 32 KB buffer and an unzipper per
  stroke, about 1 GB for 25,000 strokes. The app unzips into one buffer and hands Ink the result.
- **A save does not read the note back,** and does not touch the stored ink unless a stroke changed.
  With new ink it sets the note's id to itself, which makes SQLite reuse the old drawing's pages. A
  plain UPDATE wrote the drawing four times instead of three.
- **Lists read no ink and no documents,** and only the first 400 characters of a text.
- **A long checklist composes only the rows near the screen,** as a list should.
- **Profiles** of the start and of everyday use are packaged, so Android can compile that code when it
  installs the app. They are recorded with `tools-bench/record_profile.py`; record them again after
  large changes.

## Decisions

- **No Rust.** The design of 2026-11-24 proposed it for ink. The expensive part, building outlines, is
  already native code inside Ink; what helped was not running it. What is left on the Kotlin side is
  small beside the risk of a second implementation of the stored format.
- **The stored format and the database are unchanged.** A change of ink still writes the whole drawing,
  and SQLite writes it about three times. Splitting the drawing into parts would lower that, but every
  sync, export and migration path would have to learn it, and saving is where a mistake costs notes.
- **A row read for a list cannot be saved.** It has a type of its own, `ListedNote`, and the editor's
  save takes `NoteContent`. Neither holds ink or a document, so neither can erase them.

## Known limits

- A text note is one text field, and Compose lays all of it out again for every key.
- `InkRuntime.java` calls a step inside Ink that the library does not offer to Kotlin. The version is
  pinned, the public decoder is the fallback, and `StoredInkTest` compares both. Check it when Ink is
  upgraded.
