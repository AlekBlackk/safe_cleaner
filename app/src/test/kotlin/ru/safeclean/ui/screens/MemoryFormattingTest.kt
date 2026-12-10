package ru.safeclean.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryFormattingTest {
    @Test
    fun formatsRussianFilePlurals() {
        assertEquals("0 файлов", pluralFiles(0))
        assertEquals("1 файл", pluralFiles(1))
        assertEquals("2 файла", pluralFiles(2))
        assertEquals("4 файла", pluralFiles(4))
        assertEquals("5 файлов", pluralFiles(5))
        assertEquals("11 файлов", pluralFiles(11))
        assertEquals("14 файлов", pluralFiles(14))
        assertEquals("21 файл", pluralFiles(21))
        assertEquals("22 файла", pluralFiles(22))
        assertEquals("114 файлов", pluralFiles(114))
    }
}
