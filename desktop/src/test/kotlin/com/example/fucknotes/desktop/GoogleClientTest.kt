package com.example.fucknotes.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoogleClientTest {
    private fun read(text: String) = GoogleClient.read(text.toByteArray().inputStream())

    @Test
    fun readsTheFileAsNotepadSavesIt() {
        val client = GoogleClient("1-a.apps.googleusercontent.com", "GOCSPX-x_y")
        assertEquals(client, read("clientId=${client.id}\nclientSecret=${client.secret}\n"))
        assertEquals(client, read("\uFEFFclientId = ${client.id} \r\nclientSecret = ${client.secret} \r\n"))
    }

    @Test
    fun halfAClientIsNone() {
        assertNull(read("clientId=1\nclientSecret=\n"))
        assertNull(read(""))
    }
}
