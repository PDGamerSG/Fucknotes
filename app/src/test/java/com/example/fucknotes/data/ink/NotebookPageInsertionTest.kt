package com.example.fucknotes.data.ink

import com.example.fucknotes.data.db.AttachmentEntity
import com.example.fucknotes.data.model.AttachmentType
import org.junit.Assert.assertEquals
import org.junit.Test

class NotebookPageInsertionTest {
    @Test fun shiftsExistingPageImagesAfterInsertionPoint() {
        val attachments = listOf(
            AttachmentEntity(1, 1, "/a", AttachmentType.IMAGE, pageIndex = 0),
            AttachmentEntity(2, 1, "/b", AttachmentType.IMAGE, pageIndex = 3),
            AttachmentEntity(3, 1, "/c", AttachmentType.IMAGE, pageIndex = 4),
            AttachmentEntity(4, 1, "/d", AttachmentType.IMAGE),
        )

        val shifted = shiftAttachmentsForInsertedPage(attachments, insertAt = 3)

        assertEquals(listOf(0, 4, 5, null), shifted.map { it.pageIndex })
    }

    @Test fun insertionAfterCurrentPageIsBeforeTheNextPage() {
        assertEquals(3, insertedPageIndex(pageCount = 5, afterPage = 2))
        assertEquals(5, insertedPageIndex(pageCount = 5, afterPage = 99))
    }
}
