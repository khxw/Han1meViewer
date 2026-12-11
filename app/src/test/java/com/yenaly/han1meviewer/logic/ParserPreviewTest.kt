package com.yenaly.han1meviewer.logic

import com.yenaly.han1meviewer.logic.model.HanimeInfo
import com.yenaly.han1meviewer.logic.state.PageLoadingState
import com.yenaly.han1meviewer.logic.state.WebsiteState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserPreviewTest {

    @Test
    fun parsesPreviewPageWithFallbackSelectors() {
        val html = """
            <html><body>
              <div id="player-div-wrapper"><img src="https://example.com/header.jpg"></div>
              <div class="owl-theme">
                <div class="home-rows-videos-div">
                  <a href="/watch?v=999">
                    <img src="https://example.com/latest.jpg">
                    <div class="home-rows-videos-title">最新预告片</div>
                  </a>
                </div>
              </div>
              <div class="content-padding">
                <div id="123456">
                  <div class="preview-info-cover">
                    <img src="https://example.com/cover.jpg">
                  </div>
                  <div class="preview-info-content-padding">
                    <h4>作品标题</h4>
                    <h5><a href="/brand/1">制作商</a></h5>
                    <h5>2026-12-01</h5>
                  </div>
                </div>
                <div>
                  <h5>作品简介</h5>
                  <div class="single-video-tag"><a>校园</a></div>
                  <img class="preview-image-modal-trigger" src="https://example.com/pic1.jpg">
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val state = Parser.hanimePreview(html)

        assertTrue(state is WebsiteState.Success)
        val preview = (state as WebsiteState.Success).info
        assertEquals("https://example.com/header.jpg", preview.headerPicUrl)
        assertEquals(1, preview.latestHanime.size)
        assertEquals("999", preview.latestHanime.single().videoCode)
        assertEquals(1, preview.previewInfo.size)
        val item = preview.previewInfo.single()
        assertEquals("123456", item.videoCode)
        assertEquals("作品标题", item.videoTitle)
        assertEquals("作品简介", item.introduction)
        assertEquals("制作商", item.brand)
        assertEquals("2026-12-01", item.releaseDate)
        assertEquals(listOf("校园"), item.tags)
        assertEquals(listOf("https://example.com/pic1.jpg"), item.relatedPicsUrl)
    }

    @Test
    fun parsesSingleWrapperPreviewCard() {
        val html = """
            <div class="preview-info-item" id="987654">
              <img src="https://example.com/wrapper-cover.jpg">
              <h4>单卡片标题</h4>
              <h5><a>品牌</a></h5>
              <h5>2027/01/02</h5>
              <div class="preview-tags"><a>恋爱</a><a>喜剧</a></div>
              <img class="preview-image-modal-trigger" src="https://example.com/shot.jpg">
            </div>
        """.trimIndent()

        val state = Parser.hanimePreview(html)

        val item = (state as WebsiteState.Success).info.previewInfo.single()
        assertEquals("987654", item.videoCode)
        assertEquals("单卡片标题", item.videoTitle)
        assertEquals(listOf("恋爱", "喜剧"), item.tags)
    }

    @Test
    fun convertsNewAnimeSearchResultsToPreviewPage() {
        val list = listOf(
            HanimeInfo(
                title = "预告作品",
                coverUrl = "https://example.com/preview.jpg",
                videoCode = "123456",
                uploadTime = "11月27日",
                itemType = HanimeInfo.SIMPLIFIED,
            )
        )

        val preview = Parser.hanimePreviewFromSearch(list)

        assertEquals("https://example.com/preview.jpg", preview.headerPicUrl)
        assertEquals(1, preview.previewInfo.size)
        assertEquals("预告作品", preview.previewInfo.single().videoTitle)
        assertEquals("11月27日", preview.previewInfo.single().releaseDate)
        assertEquals("123456", preview.previewInfo.single().videoCode)
    }

    @Test
    fun parsesReleaseDateFromNewAnimeSearchCard() {
        val html = """
            <div class="home-rows-videos-wrapper">
              <a href="/watch?v=654321">
                <img src="https://example.com/search-cover.jpg">
                <div class="video-card-inner">
                  <div class="hidden-xs">11月27日</div>
                </div>
                <div class="home-rows-videos-title">搜索预告作品</div>
              </a>
            </div>
        """.trimIndent()

        val state = Parser.hanimeSearch(html)

        assertTrue(state is PageLoadingState.Success)
        val item = (state as PageLoadingState.Success).info.single()
        assertEquals("654321", item.videoCode)
        assertEquals("11月27日", item.uploadTime)
    }
}
