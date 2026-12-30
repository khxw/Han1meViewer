package com.yenaly.han1meviewer.logic

import com.yenaly.han1meviewer.logic.state.WebsiteState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserCommentTest {

    @Test
    fun parsesLegacySplitCommentsWithoutFixedChunkSize() {
        val html = """
            <html><body>
              <input name="_token" value="csrf">
              <input name="comment-user-id" value="42">
              <div id="comment-start">
                <div class="avatar"><img class="img-circle" src="https://example.com/a1.jpg"></div>
                <div>
                  <div class="comment-index-text"><a href="/user/1">Alice</a><span>2小时前</span></div>
                  <div class="comment-index-text">第一条评论</div>
                </div>
                <div class="comment-like-form-wrapper">
                  <input name="foreign_id" value="101">
                  <input name="comment-likes-count" value="5">
                  <input name="comment-likes-sum" value="3">
                  <span class="report-btn" data-reportable-id="101" data-reportable-type="comment"></span>
                </div>
                <div id="comment-reply-wrapper-101">
                  <div class="load-replies-btn" data-commentid="101">查看 2 则回覆</div>
                  <div class="comment-reply-form-wrapper">
                    <img class="img-circle" src="https://example.com/reply-form.jpg">
                  </div>
                </div>
                <div class="avatar"><img class="img-circle" src="https://example.com/a2.jpg"></div>
                <div>
                  <div class="comment-index-text"><a href="/user/2">Bob</a><span>1小时前</span></div>
                  <div class="comment-index-text">第二条评论</div>
                </div>
                <div class="comment-like-form-wrapper">
                  <input name="foreign_id" value="102">
                </div>
                <div id="comment-reply-wrapper-102"></div>
              </div>
            </body></html>
        """.trimIndent()

        val state = Parser.comments(html)

        assertTrue(state is WebsiteState.Success)
        val comments = (state as WebsiteState.Success).info
        assertEquals("42", comments.currentUserId)
        assertEquals("csrf", comments.csrfToken)
        assertEquals(2, comments.videoComment.size)
        assertEquals("Alice", comments.videoComment[0].username)
        assertEquals("101", comments.videoComment[0].replyTargetIdOrNull)
        assertEquals(2, comments.videoComment[0].replyCount)
        assertEquals(2, comments.videoComment[0].thumbDown)
        assertEquals("https://example.com/a2.jpg", comments.videoComment[1].avatar)
    }

    @Test
    fun parsesWrappedCommentItemsAndKeepsValidItemsAfterMalformedOne() {
        val html = """
            <div id="comment-start">
              <article class="comment-item">
                <div class="comment-index-text">没有正文</div>
              </article>
              <article class="comment-item">
                <img class="img-circle" src="https://example.com/b.jpg">
                <div class="comment-index-text"><a href="/user/2">Bob</a><span>刚刚</span></div>
                <div class="comment-index-text">仍然应该显示</div>
                <div class="comment-like-form-wrapper">
                  <input name="foreign_id" value="202">
                </div>
              </article>
            </div>
        """.trimIndent()

        val state = Parser.comments(html)

        val comments = (state as WebsiteState.Success).info.videoComment
        assertEquals(1, comments.size)
        assertEquals("Bob", comments.single().username)
        assertEquals("仍然应该显示", comments.single().content)
        assertFalse(comments.single().hasMoreReplies)
    }

    @Test
    fun parsesLegacyRepliesWithoutStepTwoAssumption() {
        val html = """
            <div id="reply-start-101">
              <div><img class="img-circle" src="https://example.com/r1.jpg"></div>
              <div>
                <div class="comment-index-text"><a href="/user/3">Carol</a><span>昨天</span></div>
                <div class="comment-index-text">子评论一</div>
                <div class="comment-like-form-wrapper">
                  <input name="foreign_id" value="201">
                  <input name="comment-likes-count" value="1">
                  <input name="comment-likes-sum" value="1">
                </div>
              </div>
              <div><img class="img-circle" src="https://example.com/r2.jpg"></div>
              <div>
                <div class="comment-index-text"><a href="/user/4">Dave</a><span>昨天</span></div>
                <div class="comment-index-text">子评论二</div>
                <div class="comment-like-form-wrapper">
                  <input name="foreign_id" value="202">
                </div>
              </div>
            </div>
        """.trimIndent()

        val state = Parser.commentReply(html)

        val replies = (state as WebsiteState.Success).info.videoComment
        assertEquals(2, replies.size)
        assertEquals("Carol", replies[0].username)
        assertTrue(replies[0].isChildComment)
        assertEquals("201", replies[0].replyTargetIdOrNull)
        assertEquals("Dave", replies[1].username)
    }

    @Test
    fun parsesPairedReplyNodesAndKeepsPostForeignId() {
        val html = """
            <div id="reply-start-100">
              <div class="reply-basic">
                <img class="img-circle" src="https://example.com/r1.jpg">
                <div class="comment-index-text"><a href="/user/3">Carol</a><span>昨天</span></div>
                <div class="comment-index-text">相同内容</div>
                <span class="report-btn"></span>
              </div>
              <div class="reply-post">
                <div class="comment-like-form-wrapper">
                  <input name="foreign_id" value="301">
                  <input name="comment-likes-count" value="2">
                </div>
              </div>
              <div class="reply-basic">
                <img class="img-circle" src="https://example.com/r2.jpg">
                <div class="comment-index-text"><a href="/user/3">Carol</a><span>昨天</span></div>
                <div class="comment-index-text">相同内容</div>
                <span class="report-btn"></span>
              </div>
              <div class="reply-post">
                <div class="comment-like-form-wrapper">
                  <input name="foreign_id" value="302">
                </div>
              </div>
            </div>
        """.trimIndent()

        val state = Parser.commentReply(html)

        val replies = (state as WebsiteState.Success).info.videoComment
        assertEquals(2, replies.size)
        assertEquals("301", replies[0].replyTargetIdOrNull)
        assertEquals("302", replies[1].replyTargetIdOrNull)
        assertEquals(2, replies[0].thumbUp)
    }
}
