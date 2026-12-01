package com.naryo.debloater

import org.junit.Assert.*
import org.junit.Test

class LiveNoteTest {
    @Test fun android11LayoutDoesNotInventFlags() {
        val note = LiveNote.parse(arrayOf(7,10001,"com.example.app",1))
        assertNull(note.flags)
        assertEquals(1,note.mode)
    }
    @Test fun attributionIsNotMistakenForPackageOrMode() {
        val note = LiveNote.parse(arrayOf(7,10001,"com.example.app","tag",1,0))
        assertEquals("com.example.app",note.pkg)
        assertEquals(1,note.flags)
        assertEquals(0,note.mode)
    }
    @Test fun virtualDeviceIdIsNotMistakenForFlags() {
        val note = LiveNote.parse(arrayOf("android:camera",10001,"com.example.app","tag",42,8,1))
        assertEquals(8,note.flags)
        assertEquals(1,note.mode)
    }
    @Test(expected = IllegalArgumentException::class)
    fun unknownLayoutFallsBackInsteadOfGuessing() {
        LiveNote.parse(arrayOf(7,10001,"com.example.app",0,0))
    }
}
