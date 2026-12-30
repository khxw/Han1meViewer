package com.yenaly.han1meviewer.logic.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class VideoCommentKeyTest {

    @Test
    fun duplicateCommentsReceiveDistinctListKeys() {
        fun duplicate() = VideoComments.VideoComment(
            avatar = "",
            username = "same-user",
            date = "昨天",
            content = "same-content",
            isChildComment = true,
            post = VideoComments.VideoComment.POST(),
        )

        val keyed = listOf(duplicate(), duplicate()).withUniqueStableKeys()

        assertEquals(2, keyed.size)
        assertNotEquals(keyed[0].key, keyed[1].key)
    }
}
