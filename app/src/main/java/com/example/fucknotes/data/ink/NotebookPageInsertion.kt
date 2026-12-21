package com.example.fucknotes.data.ink

import com.example.fucknotes.data.db.AttachmentEntity

/** Page-index changes when a full-page image is inserted before [insertAt]. */
fun shiftAttachmentsForInsertedPage(
    attachments: List<AttachmentEntity>,
    insertAt: Int,
): List<AttachmentEntity> = attachments.mapNotNull(NotebookPageEdit.Insert(insertAt)::remap)

fun insertedPageIndex(pageCount: Int, afterPage: Int): Int =
    (afterPage + 1).coerceIn(0, pageCount.coerceAtLeast(1))
