# Rust Ink Performance Core

## Status

Design approved for specification review. Implementation has not started.

## Problem

The editor remains responsive for small notes, but drawing cost grows with the total number of
strokes. `InkSurface` currently visits the complete stroke list for each visible notebook page on
every dry-ink frame. A resize changes the camera and causes that scan to run again with a new
viewport. Stroke bounds are cached, but the cache does not avoid the list traversal. Large notes
therefore spend frame time considering strokes that cannot appear in the current viewport.

The requested result is a Rust-based performance improvement while preserving the existing Android
application and Compose UI. A fixed 10x speedup is not assumed. The migration must demonstrate its
effect with repeatable frame and allocation measurements.

## Goals

- Reduce dry-ink query and draw preparation cost as stroke count grows.
- Keep Compose, AndroidX Ink wet-ink rendering, Room storage, exports, and current user behavior.
- Keep the existing drawing JSON format readable and writable.
- Avoid copying stroke input batches through JNI on every frame.
- Keep the app functional if the native library cannot load on a device or test environment.
- Make resizing and panning query a viewport index rather than rescan every stroke.

## Non-goals

- Replacing Compose or AndroidX Ink rendering.
- Rewriting the database or changing the persisted stroke schema.
- Moving Android pointer event handling into Rust.
- Porting the entire codec or Android Ink geometry implementation to Rust.
- Reworking unrelated uncommitted editor, toolbar, or input changes already present in the tree.

## Alternatives considered

### Rust performance core

Rust owns a compact spatial index over Kotlin-provided stroke bounds. Kotlin keeps the Android Ink
objects and renderer. A single query per dry-ink frame returns candidate stroke indices. The index
is rebuilt only when the stroke collection changes, while pan, zoom, and resize only change the
query rectangle. This gives native work a measurable, bounded interface without moving large
opaque Android objects over JNI.

### Kotlin-first index

Implement the same index in Kotlin and port it later if profiling proves the query itself is the
bottleneck. This has the lowest integration risk, but it does not meet the approved Rust-core scope
unless it becomes a fallback or an intermediate benchmark.

### Full Rust UI rewrite

Replace Compose and the Android editor with a Rust UI stack. This would change the rendering and
input pipeline, greatly expand the regression surface, and still leave Android GPU composition as a
separate cost. It is out of scope for this performance fix.

## Architecture

### Kotlin layer

Add `StrokeSpatialIndex` beside the editor ink classes. It owns a native handle and exposes
`replace(strokes: List<StrokeBounds>)`, `query(viewport: WorldRect): IntArray`, and `close()`.

`StrokeBounds` contains a stable list index and the world-space left, top, right, and bottom values.
The bounds are obtained from the existing `boundsCache` and are sent to Rust only after the stroke
list identity or size changes. Kotlin retains the `List<InkStroke>` and uses returned indices to
call `CanvasStrokeRenderer`.

The object is remembered for the lifetime of an `InkSurface` and closed with `DisposableEffect`.
The native handle is never stored in a Room entity, Compose state, or saved instance state.

### Rust layer

Create a small Rust crate under `app/src/main/rust` and compile one shared library per Android ABI.
The C ABI exposes opaque index handles and flat primitive arguments. It does not expose Rust-owned
strings, vectors, or Android types.

The index uses a uniform world-space grid. Each stroke is inserted into every cell touched by its
bounding box. A query visits overlapping cells, marks duplicate stroke indices in a reusable set,
and returns sorted indices. A grid avoids a tree allocation for every query and keeps behavior
deterministic for tests. The cell size is selected from the page scale and clamped to a practical
range so very small and very large notes do not produce pathological cell counts.

The native entry points are conceptually:

```text
index_create(cell_size) -> handle
index_clear(handle)
index_insert(handle, index, left, top, right, bottom)
index_query(handle, left, top, right, bottom) -> owned int buffer
index_free_result(buffer)
index_destroy(handle)
```

The Kotlin bridge copies only the returned integer indices. It never copies stroke input batches,
brushes, bitmaps, or rendered geometry. The exact ABI and result-buffer ownership are documented in
the Rust header and covered by native tests.

### Rendering path

The dry-ink `Canvas` keeps the existing camera matrix, page clipping, dark-reader conversion, lasso
drag handling, and `CanvasStrokeRenderer`. The current nested loop changes to this sequence:

1. Compute the visible world rectangle once.
2. Query the index once for that rectangle.
3. For notebook mode, group candidates by their page bounds and clip each visible page as today.
4. Render candidates only. Selected strokes being dragged are added explicitly if their original
   bounds fall outside the current query rectangle.

If the index is unavailable, Kotlin falls back to the existing bounds-cached full scan. A native
query failure also falls back for that frame and records a diagnostic counter without interrupting
drawing.

The index is invalidated after append, erase, move, duplicate, recolor, undo, redo, and note load.
Pan, zoom, page navigation, and window resize do not rebuild it. A resize only changes the query
rectangle and the camera matrix.

## Build and packaging

Use the Android NDK toolchain already required by the project’s device tooling. Add a reproducible
Gradle task that builds the Rust crate for the app’s supported Android ABIs and places the shared
libraries in the normal JNI packaging directories. The task must fail clearly when Rust or the NDK
is missing rather than silently producing an APK without the optimization. Debug and release
variants use the same native source and ABI list.

The Kotlin bridge loads the library once through a small `NativeInk` object. Library loading is
guarded so JVM tests and devices without the packaged ABI can exercise the fallback path.

## Data flow

```text
InkStroke list
    -> existing cached Android Ink bounds
    -> StrokeBounds[]
    -> Rust grid rebuild when list changes

camera viewport / page bounds
    -> one Rust AABB query
    -> candidate stroke indices
    -> existing Kotlin InkStroke objects
    -> existing CanvasStrokeRenderer and Android Canvas
```

The persisted drawing JSON remains unchanged. Rust does not become the source of truth for note
content. Index state is disposable and can always be reconstructed from loaded strokes.

## Correctness and failure handling

- Empty notes produce an empty index and an empty candidate list.
- Invalid or inverted bounds are normalized in Kotlin before insertion.
- Query results are deduplicated and range-checked before indexing the Kotlin stroke list.
- A stale index generation is discarded when the stroke list changes during a frame.
- Lasso and eraser operations retain their existing full-stroke semantics. The first migration only
  changes dry-ink candidate selection, avoiding behavioral changes in editing tools.
- Native load, handle creation, insertion, query, and buffer conversion failures use the Kotlin
  full-scan fallback. They are observable in debug logs and benchmark counters.
- Closing an `InkSurface` destroys its native handle exactly once.

## Testing and performance gates

### Unit tests

- Rust grid insertion, overlap queries, duplicate suppression, empty queries, boundary-touching
  rectangles, negative coordinates, and large coordinates.
- Kotlin bridge fallback when the native library is absent.
- Kotlin candidate selection equivalence against the existing full scan for generated bounds.
- Index invalidation after append, erase, move, duplicate, recolor, undo, redo, and load.

### Instrumentation tests

- Existing editor drawing, lasso, notebook page, resize, dark-reader, and save/reopen tests.
- A generated large note with strokes on distant pages verifies that off-screen strokes never reach
  the renderer.
- Rotation and window-size changes verify that the native index is reused while the viewport query
  changes.

### Benchmark

Add a repeatable benchmark harness that creates notes with 1,000, 5,000, 10,000, and 25,000
strokes distributed across notebook pages. For each size, record dry-frame CPU time, candidate
count, allocations, dropped frames during pan, and resize latency. Capture a baseline from the
current Kotlin scan and compare it with the indexed path on the same device and build variant.

The change is accepted only if candidate counts scale with visible content, the indexed path does
not regress small notes, and the benchmark shows a material reduction in frame work for large
notes. The report must state the measured speedup and whether it approaches the requested 10x
target.

## Rollout sequence

1. Add the Rust crate, bridge, ABI packaging, and native unit tests.
2. Add the Kotlin index wrapper and fallback behavior without changing rendering.
3. Integrate candidate queries into `InkSurface` behind a debug-selectable flag.
4. Run equivalence tests and the baseline/indexed benchmark.
5. Remove the temporary flag if the indexed path passes correctness and performance gates.
6. Run the full JVM, instrumentation, lint, debug assembly, and release assembly checks.

## Open implementation decisions

- Confirm the installed Android NDK version and supported device ABIs before adding the Gradle Rust
  build task.
- Choose the grid cell-size heuristic from benchmark data while keeping the public native ABI fixed.
- Decide whether benchmark counters are debug-only logs or a test-only callback before integration.
