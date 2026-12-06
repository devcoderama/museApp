package com.devcoderama.museapp.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test GroupEntity.memberIds — JSON array id akun di [GroupEntity.memberIdsJson].
 * Perilaku saat ini: JSON tidak valid / bukan array string dimaafkan
 * menjadi list kosong (runCatching + getOrDefault), bukan melempar.
 */
class GroupEntityTest {

    @Test
    fun emptyJsonArray_returnsEmptyList() {
        assertEquals(emptyList<String>(), GroupEntity(title = "G", memberIdsJson = "[]").memberIds)
    }

    @Test
    fun defaultMemberIdsJson_isEmptyList() {
        assertEquals(emptyList<String>(), GroupEntity(title = "G").memberIds)
    }

    @Test
    fun validJsonArray_returnsIdsInOrder() {
        val group = GroupEntity(title = "G", memberIdsJson = """["abc123","def456","ghi789"]""")
        assertEquals(listOf("abc123", "def456", "ghi789"), group.memberIds)
    }

    @Test
    fun jsonWithWhitespace_returnsIds() {
        val group = GroupEntity(title = "G", memberIdsJson = """ [ "x" , "y" ] """)
        assertEquals(listOf("x", "y"), group.memberIds)
    }

    @Test
    fun emptyString_returnsEmptyList() {
        assertEquals(emptyList<String>(), GroupEntity(title = "G", memberIdsJson = "").memberIds)
    }

    @Test
    fun brokenJson_returnsEmptyList() {
        assertEquals(emptyList<String>(), GroupEntity(title = "G", memberIdsJson = "[\"a\",").memberIds)
        assertEquals(emptyList<String>(), GroupEntity(title = "G", memberIdsJson = "not json").memberIds)
    }

    @Test
    fun jsonObjectInsteadOfArray_returnsEmptyList() {
        assertEquals(emptyList<String>(), GroupEntity(title = "G", memberIdsJson = """{"a":1}""").memberIds)
    }

    @Test
    fun jsonArrayWithNonStringElement_returnsEmptyList() {
        assertEquals(emptyList<String>(), GroupEntity(title = "G", memberIdsJson = """["a",1]""").memberIds)
    }

    @Test
    fun singleId_returnsSingleElementList() {
        val group = GroupEntity(title = "G", memberIdsJson = """["only-one"]""")
        assertEquals(listOf("only-one"), group.memberIds)
        assertTrue(group.memberIds.contains("only-one"))
    }
}
