package com.example.fucknotes.data.ink;

import android.annotation.SuppressLint;
import androidx.ink.storage.StrokeInputBatchSerializationNative;
import androidx.ink.strokes.ImmutableStrokeInputBatch;

/**
 * The one step of Ink's own decoder that reads a path, without the 32 KB buffer and the new
 * unzipper it makes for each stroke. In Java because the library keeps the step from Kotlin callers;
 * the library's version is pinned, and InkDecodeTest compares the two decoders.
 */
@SuppressLint("RestrictedApi")
final class InkRuntime {
    private InkRuntime() {}

    static ImmutableStrokeInputBatch inputs(byte[] stored, int size) {
        long pointer = StrokeInputBatchSerializationNative.INSTANCE.newFromProto(null, stored, 0, size);
        if (pointer == 0) throw new IllegalStateException("Not a stroke");
        return ImmutableStrokeInputBatch.Companion.wrapNative(pointer);
    }
}
