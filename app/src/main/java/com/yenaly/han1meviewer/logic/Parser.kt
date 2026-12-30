package com.yenaly.han1meviewer.logic

import android.annotation.SuppressLint
import android.util.Log
import com.yenaly.han1meviewer.EMPTY_STRING
import com.yenaly.han1meviewer.HanimeConstants.HANIME_URL
import com.yenaly.han1meviewer.HanimeResolution
import com.yenaly.han1meviewer.LOCAL_DATE_FORMAT
import com.yenaly.han1meviewer.Preferences
import com.yenaly.han1meviewer.Preferences.isAlreadyLogin
import com.yenaly.han1meviewer.R
import com.yenaly.han1meviewer.logic.exception.LoginStateExpiredException
import com.yenaly.han1meviewer.logic.exception.ParseException
import com.yenaly.han1meviewer.logic.model.HanimeInfo
import com.yenaly.han1meviewer.logic.model.HanimePreview
import com.yenaly.han1meviewer.logic.model.HanimeVideo
import com.yenaly.han1meviewer.logic.model.CreatorUploadingItem
import com.yenaly.han1meviewer.logic.model.HomePage
import com.yenaly.han1meviewer.logic.model.MyListItems
import com.yenaly.han1meviewer.logic.model.MySubscriptions
import com.yenaly.han1meviewer.logic.model.Playlists
import com.yenaly.han1meviewer.logic.model.SubscriptionItem
import com.yenaly.han1meviewer.logic.model.SubscriptionVideosItem
import com.yenaly.han1meviewer.logic.model.UserAccount
import com.yenaly.han1meviewer.logic.model.VideoComments
import com.yenaly.han1meviewer.logic.state.PageLoadingState
import com.yenaly.han1meviewer.logic.state.VideoLoadingState
import com.yenaly.han1meviewer.logic.state.WebsiteState
import com.yenaly.han1meviewer.toVideoCode
import kotlinx.datetime.LocalDate
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.select.Elements

/**
 * @project Han1meViewer
 * @author Yenaly Liew
 * @time 2023/07/31 031 16:43
 */
object Parser {

    /**
     * 所需 Regex
     */
    object Regex {
        val videoSource = Regex("""const source = '(.+)'""")
        val viewAndUploadTime = Regex("""(觀看次數|观看次数)：(.+次) *(\d{4}-\d{2}-\d{2})""")
    }

    fun extractTokenFromLoginPage(body: String): String {
        val parseBody = Jsoup.parse(body).body()
        return parseBody.selectFirst("input[name=_token]")?.attr("value")
            ?: throw ParseException("Can't find csrf token from login page.")
    }

    fun homePageVer2(body: String): WebsiteState<HomePage> {
        val isAVSite = Preferences.baseUrl == HANIME_URL[3]
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value") // csrf token
        val homePageParse = parseBody.select("div[id=home-rows-wrapper] > div")

        // 用户信息
        val userInfo = parseBody.selectFirst("div[id=user-modal-dp-wrapper]")
        val avatarUrl: String? = userInfo?.selectFirst("img")?.absUrl("src")
        val username: String? = userInfo?.getElementById("user-modal-name")?.text()
        val userHomePageLink = parseBody.getElementById("user-modal-trigger")?.attr("href")?:""

        if (isAlreadyLogin && isLoginStateExpired(userHomePageLink, username)) {
            return WebsiteState.Error(LoginStateExpiredException(getString(R.string.login_state_expired)))
        }

        val userIdRegex = Regex("""/user/(\d+)""")
        val userId: String = userIdRegex.find(userHomePageLink)?.groupValues?.get(1) ?: ""
        Log.i("userInfo","name:$username;id:$userId")

        // 头图及其描述
        val bannerCSS = parseBody.selectFirst("div[id=home-banner-wrapper]")
        val bannerImg = bannerCSS?.previousElementSibling()
        val bannerTitle = bannerImg?.selectFirst("img")?.attr("alt")
            .logIfParseNull(Parser::homePageVer2.name, "bannerTitle")
        val bannerPic = bannerImg?.select("img")?.let { imgList ->
            imgList.getOrNull(1)?.absUrl("src") ?: imgList.getOrNull(0)?.absUrl("src")
        }?.logIfParseNull(Parser::homePageVer2.name, "bannerPic")
        val bannerDesc = bannerCSS?.selectFirst("h4")?.ownText()
        val bannerVideoCodeScript = parseBody.select("script")
            .firstOrNull{ it.data().contains("watch?v=")}
            ?.data()
        val regex = Regex("""watch\?v=(\d+)""")
        var bannerVideoCode = bannerVideoCodeScript?.let { script ->
            regex.find(script)?.groupValues?.get(1)
        }
        // 目前先判断注释里的，以后可能会有变化
        if (bannerVideoCode == null) {
            bannerCSS?.traverse { node, _ ->
                if (node is Comment) {
                    node.data.toVideoCode()?.let {
                        bannerVideoCode = it
                        return@traverse
                    }
                }
            }
        }
        bannerVideoCode.logIfParseNull(Parser::homePageVer2.name, "bannerVideoCode")
        val banner = if (bannerTitle != null && bannerPic != null) {
            HomePage.Banner(
                title = bannerTitle, description = bannerDesc,
                picUrl = bannerPic, videoCode = bannerVideoCode,
            )
        } else null

        // 主页模块
        val latestReleaseClass = homePageParse.getOrNull(0) // 最新上市
        val latestUploadClass = homePageParse.getOrNull(1)  //最新上传
        val ecchiAnimeClass = homePageParse.getOrNull(2)  //里番
        val shortEpisodeAnimeClass = homePageParse.getOrNull(3)  // 泡面番
        val motionAnimeClass = homePageParse.getOrNull(5)  // Motion Anime
        val threeDCGClass = homePageParse.getOrNull(6)  //3DCG
        val twoPointFiveDAnimeClass = homePageParse.getOrNull(7)  // 2.5D
        val twoDAnimeClass = homePageParse.getOrNull(8)  // 2D
        val aiGeneratedClass = homePageParse.getOrNull(10)  // AI生成
        val mmdClass = homePageParse.getOrNull(11)  //  MMD
        val cosplayClass = homePageParse.getOrNull(12)  // Cosplay
        val watchingNowClass = homePageParse.getOrNull(13)  // 他们在看

        val newAnimeTrailerClass = homePageParse.getOrNull(if (isAVSite) 13 else 12)

        val latestReleaseList = latestReleaseClass.extractHanimeInfo()
        val latestHanimeList = mutableListOf<HanimeInfo>()
        if (isAVSite){
            latestHanimeList.addAll(latestUploadClass.extractHanimeInfo())
        } else {
            latestHanimeList.addAll(latestUploadClass.extractHanimeInfo())
        }
        val ecchiAnimeList = ecchiAnimeClass.extractHanimeInfo()
        val shortEpisodeAnimeList = shortEpisodeAnimeClass.extractHanimeInfo()
        val motionAnimeList = motionAnimeClass.extractHanimeInfo()
        val threeDCGList = threeDCGClass.extractHanimeInfo()
        val twoPointFiveDAnimeList = twoPointFiveDAnimeClass.extractHanimeInfo()
        val twoDAnimeList = mutableListOf<HanimeInfo>()
        if (isAVSite){
            twoDAnimeList.addAll(twoDAnimeClass.extractHanimeInfo())
        } else {
            twoDAnimeList.addAll(twoDAnimeClass.extractHanimeInfo())
        }

        val aiGeneratedList = aiGeneratedClass.extractHanimeInfo()
        val mmdList = mmdClass.extractHanimeInfo()
        val cosplayList = cosplayClass.extractHanimeInfo()
        val watchingNowList = watchingNowClass.extractHanimeInfo()

        val newAnimeTrailerList = mutableListOf<HanimeInfo>()
        if (isAVSite){
            newAnimeTrailerList.addAll(newAnimeTrailerClass.extractHanimeInfo())
        } else {
            val newAnimeTrailerItems =
                newAnimeTrailerClass?.select("a")
            newAnimeTrailerItems?.forEach { newAnimeTrailerItem ->
                val videoCode = newAnimeTrailerItem.attr("href").toVideoCode()

                val coverUrl = newAnimeTrailerItem.selectFirst("img")?.absUrl("src")
                    ?.ifBlank { newAnimeTrailerItem.selectFirst("img")?.attr("src") }
                val title = newAnimeTrailerItem.selectFirst("div.home-rows-videos-title")?.text()
                if (title == null || coverUrl == null || videoCode == null) return@forEach
                newAnimeTrailerList.add(
                    HanimeInfo(
                        title = title,
                        coverUrl = coverUrl,
                        videoCode = videoCode,
                        duration = "",
                        currentArtist = null,
                        views = null,
                        uploadTime = null,
                        genre = null,
                        itemType = HanimeInfo.SIMPLIFIED
                    )
                )
            }
        }

        // emit!
        return WebsiteState.Success(
            HomePage(
                csrfToken,
                avatarUrl, username, banner = banner,
                latestHanime = latestHanimeList,
                latestRelease = latestReleaseList,
                ecchiAnime = ecchiAnimeList,
                shortEpisodeAnime = shortEpisodeAnimeList,
                twoPointFiveDAnime = twoPointFiveDAnimeList,
                threeDCG = threeDCGList,
                motionAnime = motionAnimeList,
                twoDAnime = twoDAnimeList,
                aiGenerated = aiGeneratedList,
                mmd = mmdList,
                cosplay = cosplayList,
                watchingNow = watchingNowList,
                newAnimeTrailer = newAnimeTrailerList,
                userId = userId
            )
        )
    }

    private fun isLoginStateExpired(userHomePageLink: String, username: String?): Boolean {
        return userHomePageLink.contains("/login") || username.isNullOrBlank()
    }

    private fun getString(resId: Int) = com.yenaly.yenaly_libs.utils.applicationContext.getString(resId)
    fun Element?.extractHanimeInfo(selector: String = "div[class^=horizontal-card]"): MutableList<HanimeInfo> {
        val resultList = mutableListOf<HanimeInfo>()
        this?.select(selector)?.forEach { item ->
            hanimeNormalItemVer2(item)?.let { hanimeInfo ->
                resultList.add(hanimeInfo)
            }
        }
        return resultList
    }

    fun hanimeSearch(body: String): PageLoadingState<MutableList<HanimeInfo>> {
        val parseBody = Jsoup.parse(body).body()
        val allContentsClass =
            parseBody.getElementsByClass("content-padding-new").firstOrNull()
        val allSimplifiedContentsClass =
            parseBody.getElementsByClass("home-rows-videos-wrapper").firstOrNull()

        // emit!
        if (allContentsClass != null) {
            return hanimeSearchNormalVer2(allContentsClass)
        } else if (allSimplifiedContentsClass != null) {
            return hanimeSearchSimplified(allSimplifiedContentsClass)
        }
        return PageLoadingState.Success(mutableListOf())
    }

    private fun hanimeNormalItemVer2(hanimeSearchItem: Element): HanimeInfo? {
        val title =
            hanimeSearchItem.selectFirst("div.title, h4.video-title")?.text()?.trim()
                .logIfParseNull(Parser::hanimeNormalItemVer2.name, "title")
        val coverUrl =
            hanimeSearchItem.select("img").getOrNull(0)?.absUrl("src")
                .logIfParseNull(Parser::hanimeNormalItemVer2.name, "coverUrl")
        val videoCode =
            hanimeSearchItem.select("a").getOrNull(0)?.absUrl("href")?.toVideoCode()
                .logIfParseNull(Parser::hanimeNormalItemVer2.name, "videoCode")
        if (title == null || coverUrl == null || videoCode == null) return null
        val durationAndViews = hanimeSearchItem.select("div[class^=thumb-container]")
        val duration = durationAndViews.select("div[class^=duration]").text()
        val views = durationAndViews.select("div[class^=stat-item]").getOrNull(1)?.text()
        val artistAndUploadTime = hanimeSearchItem.selectFirst("div.subtitle a, div.video-meta-data a")!!.text().trim()
        var artist = ""
        var uploadTime = ""
        if (artistAndUploadTime.contains("•")) {
            val parts = artistAndUploadTime.split("•").map { it.trim() }
            artist = parts[0].trim()
            uploadTime = parts[1].trim()
        }
        val infoBoxes = hanimeSearchItem.selectFirst(".stats-container .stat-item")
        val reviews = infoBoxes?.ownText()?.trim() ?: ""
        return HanimeInfo(
            title = title,
            coverUrl = coverUrl,
            videoCode = videoCode,
            duration = duration.logIfParseNull(Parser::hanimeNormalItemVer2.name, "duration"),
            currentArtist = artist,
            views = views.logIfParseNull(Parser::hanimeNormalItemVer2.name, "views"),
            uploadTime = uploadTime,
            genre = null,
            itemType = HanimeInfo.NORMAL,
            reviews = reviews
        )
    }

    // 每一个简化版视频单元
    private fun hanimeSimplifiedItem(hanimeSearchItem: Element): HanimeInfo? {
        val videoCode = hanimeSearchItem.attr("href").toPreviewVideoCode()
            .logIfParseNull(Parser::hanimeSimplifiedItem.name, "videoCode")
        val coverUrl = hanimeSearchItem.selectFirst("img")?.absUrl("src")
            ?.ifBlank { hanimeSearchItem.selectFirst("img")?.attr("src") }
            .logIfParseNull(Parser::hanimeSimplifiedItem.name, "coverUrl")
        val title = hanimeSearchItem.selectFirst("div[class=home-rows-videos-title]")?.text()
            .logIfParseNull(Parser::hanimeSimplifiedItem.name, "title")
        if (videoCode == null || coverUrl == null || title == null) return null
        // “新番预告”搜索结果会在封面左上角显示发布日期，例如“11月27日”。
        val uploadTime = hanimeSearchItem
            .selectFirst("div.video-card-inner > div.hidden-xs")
            ?.text()
            ?.trim()
            ?.takeIf(String::isNotBlank)
        return HanimeInfo(
            title = title,
            coverUrl = coverUrl,
            videoCode = videoCode,
            uploadTime = uploadTime,
            itemType = HanimeInfo.SIMPLIFIED
        )
    }

    // 出来后是正常视频单元的页面用这个
    private fun hanimeSearchNormalVer2(
        allContentsClass: Element,
    ): PageLoadingState<MutableList<HanimeInfo>> {
        val hanimeSearchList = mutableListOf<HanimeInfo>()
        val hanimeSearchItems =
            allContentsClass.select("div[class^=horizontal-card]")
        if (hanimeSearchItems.isEmpty()) {
            return PageLoadingState.NoMoreData
        } else {
            hanimeSearchItems.forEach { hanimeSearchItem ->
                hanimeNormalItemVer2(hanimeSearchItem)?.let(hanimeSearchList::add)
            }
        }
        Log.d("search_result", "$hanimeSearchList")
        return PageLoadingState.Success(hanimeSearchList)
    }

    // 出来后是简化版视频单元的页面用这个
    private fun hanimeSearchSimplified(
        allSimplifiedContentsClass: Element,
    ): PageLoadingState<MutableList<HanimeInfo>> {
        val hanimeSearchList = mutableListOf<HanimeInfo>()
        val hanimeSearchItems = allSimplifiedContentsClass.children()
        if (hanimeSearchItems.isEmpty()) {
            return PageLoadingState.NoMoreData
        } else hanimeSearchItems.forEach { hanimeSearchItem ->
            hanimeSimplifiedItem(hanimeSearchItem)?.let(hanimeSearchList::add)
        }
        return PageLoadingState.Success(hanimeSearchList)
    }

    fun hanimeVideoVer2(body: String): VideoLoadingState<HanimeVideo> {
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value") // csrf token

        val currentUserId =
            parseBody.selectFirst("input[name=like-user-id]")?.attr("value") // current user id

        val title = parseBody.getElementById("shareBtn-title")?.text()
            .throwIfParseNull(Parser::hanimeVideoVer2.name, "title")

        var likeStatus = parseBody.selectFirst("[name=like-status]")
            ?.attr("value")
        Log.i("likeStatus", likeStatus.toString())
        if (!likeStatus.isNullOrEmpty()) {
            likeStatus = "1"
        }
        var unlikeStatus = parseBody.selectFirst("[name=unlike-status]")
            ?.attr("value")
        if (!unlikeStatus.isNullOrEmpty()) {
            unlikeStatus = "1"
        }
        val likesCount = parseBody.selectFirst("input[name=likes-count]")
            ?.attr("value")?.toIntOrNull()
        val unlikesCount = parseBody.selectFirst("input[name=unlikes-count]")
            ?.attr("value")?.toIntOrNull()
        val videoDetailWrapper = parseBody.selectFirst("div[class=video-details-wrapper]")
        val videoCaptionText = videoDetailWrapper?.selectFirst("div[class^=video-caption-text]")
        val chineseTitle = videoCaptionText?.previousElementSibling()?.ownText()
        val introduction = videoCaptionText?.ownText()
        val uploadTimeWithViews = videoDetailWrapper?.selectFirst("div > div > div")?.text()
        val uploadTimeWithViewsGroups = uploadTimeWithViews?.let {
            Regex.viewAndUploadTime.find(it)?.groups
        }
        val uploadTime = uploadTimeWithViewsGroups?.get(3)?.value?.let { time ->
            runCatching {
                LocalDate.parse(time, LOCAL_DATE_FORMAT)
            }.getOrNull()
        }

        val views = uploadTimeWithViewsGroups?.get(2)?.value

        val tags = parseBody.getElementsByClass("single-video-tag")
        val tagListWithLikeNum = mutableListOf<String>()
        tags.forEach { tag ->
            val child = tag.childOrNull(0)
            if (child != null && child.hasAttr("href")) {
                tagListWithLikeNum.add(child.text())
            }
        }
        val tagList = tagListWithLikeNum.map {
            it.substringBefore(" (")
                .removePrefix("#")
                .trim()
        }
        val myListCheckboxWrapper = parseBody.select("div[class~=playlist-checkbox-wrapper]")
        val myListInfo = mutableListOf<HanimeVideo.MyList.MyListInfo>()
        myListCheckboxWrapper.forEach {
            val listTitle = it.selectFirst("span")?.ownText()
                .logIfParseNull(Parser::hanimeVideoVer2.name, "myListTitle", loginNeeded = true)
            val listInput = it.selectFirst("input")
            val listCode = listInput?.attr("id")
                .logIfParseNull(Parser::hanimeVideoVer2.name, "myListCode", loginNeeded = true)
            val isSelected = listInput?.hasAttr("checked") == true
            if (listTitle != null && listCode != null) {
                myListInfo += HanimeVideo.MyList.MyListInfo(
                    code = listCode, title = listTitle, isSelected = isSelected
                )
            }
        }
        val isWatchLater = parseBody.getElementById("playlist-save-checkbox")
            ?.selectFirst("input")?.hasAttr("checked") == true
        val myList = HanimeVideo.MyList(isWatchLater = isWatchLater, myListInfo = myListInfo)

        val playlistWrapper = parseBody.selectFirst("div.video-playlist-wrapper")
            ?: parseBody.selectFirst("div[id=video-playlist-wrapper]")
        val playlist = playlistWrapper?.let {
            val playlistVideoList = mutableListOf<HanimeInfo>()
            val playlistScroll = it.getElementById("playlist-scroll")
            if (playlistScroll != null) {
                val children = playlistScroll.children()
                if (children.firstOrNull()?.hasClass("playlist-hover-wrap") == true) {
                    // 新版页面结构
                    val playlistName = it.selectFirst("#playlist-top-block h4 a")?.text()
                    children.forEach { child ->
                        val dataHref = child.attr("data-href")
                        val videoCode = dataHref.toVideoCode()
                            .throwIfParseNull(Parser::hanimeVideoVer2.name, "videoCode")
                        val thumbContainer = child.selectFirst(".thumb-container")
                        val coverUrl = thumbContainer?.selectFirst("img.main-thumb")?.absUrl("src")
                            .throwIfParseNull(Parser::hanimeVideoVer2.name, "playlistEachCoverUrl")
                        val title = child.selectFirst("h4.video-title a")?.text()
                            .throwIfParseNull(Parser::hanimeVideoVer2.name, "playlistEachTitle")
                        val duration = thumbContainer?.selectFirst(".duration")?.text()
                        val statItems = thumbContainer?.select(".stat-item")
                        val reviews = statItems?.firstOrNull()?.ownText()?.trim()
                        val views = statItems?.getOrNull(1)?.text()
                        val isPlaying = child.hasClass("videos-scroll")
                        val artist = child.selectFirst(".meta-author a")?.text()
                        val genre = child.selectFirst(".meta-stats a")?.text()
                        val uploadTime = child.selectFirst(".meta-stats span")?.text()
                        playlistVideoList.add(
                            HanimeInfo(
                                title = title, coverUrl = coverUrl,
                                videoCode = videoCode,
                                duration = duration.logIfParseNull(
                                    Parser::hanimeVideoVer2.name,
                                    "$title duration"
                                ),
                                views = views.logIfParseNull(
                                    Parser::hanimeVideoVer2.name,
                                    "$title views"
                                ),
                                isPlaying = isPlaying,
                                itemType = HanimeInfo.NORMAL,
                                currentArtist = artist,
                                reviews = reviews,
                                genre = genre,
                                uploadTime = uploadTime
                            )
                        )
                    }
                    HanimeVideo.Playlist(playlistName = playlistName, video = playlistVideoList)
                } else {
                    // 旧版页面结构（兼容兜底）
                    val playlistName = it.selectFirst("div > div > h4")?.text()
                    children.forEach { parent ->
                        if (parent.tagName() == "a") {
                            return@forEach
                        }
                        val videoCode = parent.selectFirst("div > a")?.absUrl("href")?.toVideoCode()
                            .throwIfParseNull(Parser::hanimeVideoVer2.name, "videoCode")
                        val cardMobilePanel = parent.selectFirst("div[class^=card-mobile-panel]")
                        val eachTitleCover = cardMobilePanel?.select("div > div > div > img")?.getOrNull(1)
                        val eachIsPlaying = cardMobilePanel?.select("div > div > div > div")
                            ?.firstOrNull()
                            ?.text()
                            ?.contains("播放") == true
                        val cardMobileDuration = cardMobilePanel?.select("div[class*=card-mobile-duration]")
                        val eachDuration = cardMobileDuration?.firstOrNull()?.text()
                        val eachViews = cardMobileDuration?.getOrNull(2)?.text()
                        val playlistEachCoverUrl = eachTitleCover?.absUrl("src")
                            .throwIfParseNull(Parser::hanimeVideoVer2.name, "playlistEachCoverUrl")
                        val playlistEachTitle = eachTitleCover?.attr("alt")
                            .throwIfParseNull(Parser::hanimeVideoVer2.name, "playlistEachTitle")
                        val artist = cardMobilePanel?.selectFirst("a.card-mobile-user")?.text()
                        val infoBoxes = cardMobilePanel?.select("div.card-mobile-duration.card-playlist-large")
                        val reviews = infoBoxes?.firstOrNull()?.ownText()?.trim()
                        playlistVideoList.add(
                            HanimeInfo(
                                title = playlistEachTitle, coverUrl = playlistEachCoverUrl,
                                videoCode = videoCode,
                                duration = eachDuration.logIfParseNull(
                                    Parser::hanimeVideoVer2.name,
                                    "$playlistEachTitle duration"
                                ),
                                views = eachViews.logIfParseNull(
                                    Parser::hanimeVideoVer2.name,
                                    "$playlistEachTitle views"
                                ),
                                isPlaying = eachIsPlaying,
                                itemType = HanimeInfo.NORMAL,
                                currentArtist = artist,
                                reviews = reviews
                            )
                        )
                    }
                    HanimeVideo.Playlist(playlistName = playlistName, video = playlistVideoList)
                }
            } else {
                null
            }
        }

        val relatedAnimeList = mutableListOf<HanimeInfo>()
        val relatedTabContent = parseBody.getElementById("related-tabcontent")

        relatedTabContent?.also {
            val children = it.childOrNull(0)?.children()
            val isSimplified =
                children?.getOrNull(0)?.select("a")?.getOrNull(0)
                    ?.getElementsByClass("home-rows-videos-div")
                    ?.firstOrNull() != null
            if (isSimplified) {
                for (each in children) {
                    val eachContent = each.selectFirst("a")
                    val homeRowsVideosDiv =
                        eachContent?.getElementsByClass("home-rows-videos-div")?.firstOrNull()

                    if (homeRowsVideosDiv != null) {
                        val eachVideoCode = eachContent.absUrl("href").toVideoCode() ?: continue
                        val eachCoverUrl = homeRowsVideosDiv.selectFirst("img")?.absUrl("src")
                            .throwIfParseNull(Parser::hanimeVideoVer2.name, "eachCoverUrl")
                        val eachTitle =
                            homeRowsVideosDiv.selectFirst("div[class$=title]")?.text()
                                .throwIfParseNull(Parser::hanimeVideoVer2.name, "eachTitle")
                        relatedAnimeList.add(
                            HanimeInfo(
                                title = eachTitle, coverUrl = eachCoverUrl,
                                videoCode = eachVideoCode,
                                itemType = HanimeInfo.SIMPLIFIED
                            )
                        )
                    }
                }
            } else {
                relatedAnimeList.addAll(relatedTabContent.extractHanimeInfo())
//                children?.forEachStep2 { each ->
//                    Log.i("children",each.toString())
//                    relatedAnimeList.addAll(each.extractHanimeInfo())
////                    val item = each.select("div[class^=video-item-container]")[0]
////                    hanimeNormalItemVer2(item)?.let(relatedAnimeList::add)
//                }
            }
        }
        Log.d("related_anime_list", relatedAnimeList.toString())

        val hanimeResolution = HanimeResolution()
        val videoClass = parseBody.selectFirst("video[id=player]")
        val videoCoverUrl = videoClass?.absUrl("poster").orEmpty()
        var hasVideoSource = false
        videoClass?.children()?.forEach { source ->
            // 2026-12 站点把 <source> 地址移到了 data-src，由页面脚本写回 src。
            // 优先读取 data-src，旧页面则回退 src，避免解析出空地址。
            val rawUrl = source.videoSourceUrl()
            if (rawUrl.isBlank()) return@forEach
            val rawResolution = source.attr("size").ifBlank { source.attr("label") }
            val resolution = rawResolution
                .takeIf(String::isNotBlank)
                ?.let { if (it.endsWith("P", ignoreCase = true)) it else "${it}P" }
            val videoType = source.attr("type")
            hanimeResolution.parseResolution(resolution, rawUrl, videoType)
            hasVideoSource = true
        }
        if (!hasVideoSource) {
            val playerDivWrapper = parseBody.selectFirst("div[id=player-div-wrapper]")
            playerDivWrapper?.select("script")?.let { scripts ->
                for (script in scripts) {
                    val data = script.data()
                    if (data.isBlank()) continue
                    val result =
                        Regex.videoSource.find(data)?.groups?.get(1)?.value ?: continue
                    hanimeResolution.parseResolution(null, result)
                    break
                }
            }
        }

        val artistAvatarUrl = parseBody
            .select("div.video-details-wrapper > div > a > div > img[style*='position: absolute'][style*='border-radius: 50%']")
            .attr("src")
        val artistNameCSS = parseBody.getElementById("video-artist-name")
        val artistGenre = artistNameCSS?.nextElementSibling()?.text()?.trim()
        val artistName = artistNameCSS?.text()?.trim()
        val postCSS = parseBody.getElementById("video-subscribe-form")
        val post = postCSS?.let {
            val userId = it.selectFirst("input[name=subscribe-user-id]")?.attr("value")
            val artistId = it.selectFirst("input[name=subscribe-artist-id]")?.attr("value")
            val isSubscribed = it.selectFirst("input[name=subscribe-status]")?.attr("value")
            if (userId != null && artistId != null && isSubscribed != null) {
                HanimeVideo.Artist.POST(
                    userId = userId,
                    artistId = artistId,
                    isSubscribed = isSubscribed == "1"
                )
            } else null
        }
        val artist = if (artistName != null && artistGenre != null) {
            HanimeVideo.Artist(
                name = artistName,
                avatarUrl = artistAvatarUrl,
                genre = artistGenre,
                post = post,
            )
        } else null
        val originalComic = parseBody.selectFirst("a.video-comic-btn")?.attr("href")

        return VideoLoadingState.Success(
            HanimeVideo(
                title = title, coverUrl = videoCoverUrl,
                chineseTitle = chineseTitle.logIfParseNull(
                    Parser::hanimeVideoVer2.name,
                    "chineseTitle"
                ),
                uploadTime = uploadTime.logIfParseNull(Parser::hanimeVideoVer2.name, "uploadTime"),
                views = views.logIfParseNull(Parser::hanimeVideoVer2.name, "views"),
                introduction = introduction.logIfParseNull(
                    Parser::hanimeVideoVer2.name,
                    "introduction"
                ),
                videoUrls = hanimeResolution.toResolutionLinkMap(),
                tags = tagList,
                myList = myList,
                playlist = playlist,
                relatedHanimes = relatedAnimeList,
                artist = artist.logIfParseNull(Parser::hanimeVideoVer2.name, "artist"),
                favTimes = likesCount,
                isFav = likeStatus == "1",
                unlikesCount = unlikesCount,
                isUnlike = unlikeStatus == "1",
                csrfToken = csrfToken,
                currentUserId = currentUserId,
                originalComic = originalComic
            )
        )
    }

    fun hanimePreview(body: String): WebsiteState<HanimePreview> {
        val parseBody = Jsoup.parse(body).body()

        val latestHanimeList = extractPreviewLatestHanime(parseBody)
        val previewInfo = extractPreviewInfo(parseBody)

        val headerPicUrl = sequenceOf(
            "div[id=player-div-wrapper] img",
            ".preview-header-wrapper img",
            ".preview-page-header img",
            "[class*=preview][class*=header] img",
        ).firstNotNullOfOrNull { selector ->
            parseBody.selectFirst(selector)?.absUrl("src")?.takeIf(String::isNotBlank)
        }
        val navigationScope = parseBody.selectFirst(".hidden-md.hidden-lg")
        val hasPrevious = navigationScope?.select("div[style*=left]")?.isNotEmpty() == true ||
            parseBody.select("a, button").any {
                it.text().trim().let { text ->
                    text.contains("上一") || text.contains("前月") || text.contains("上个月")
                }
            }
        val hasNext = navigationScope?.select("div[style*=right]")?.isNotEmpty() == true ||
            parseBody.select("a, button").any {
                it.text().trim().let { text ->
                    text.contains("下一") || text.contains("次月") || text.contains("下个月")
                }
            }

        return WebsiteState.Success(
            HanimePreview(
                headerPicUrl = headerPicUrl,
                hasPrevious = hasPrevious,
                hasNext = hasNext,
                latestHanime = latestHanimeList,
                previewInfo = previewInfo
            )
        )
    }

    private fun extractPreviewLatestHanime(parseBody: Element): List<HanimeInfo> {
        val items = linkedSetOf<Element>()
        items.addAll(
            parseBody.select(
                "div[class=home-rows-videos-div], .preview-latest-item, .preview-tour-item"
            )
        )
        parseBody.select("div[class$=owl-theme]").forEach { carousel ->
            carousel.select("a[href*=watch]").forEach { link ->
                items.add(link.parents().firstOrNull {
                    it.selectFirst("img") != null && it.selectFirst("[class*=title]") != null
                } ?: link)
            }
        }
        return items.mapNotNull { item ->
            val link = item.selectFirst("a[href*=watch]") ?: item.closest("a[href*=watch]")
            val href = link?.let { it.absUrl("href").ifBlank { it.attr("href") } }
            val videoCode = href?.toPreviewVideoCode()
            val coverUrl = item.selectFirst("img")?.let { image ->
                image.absUrl("src").ifBlank { image.attr("src") }
            }?.takeIf(String::isNotBlank)
            val title = item.selectFirst(
                "div[class$=title], .video-title, h4, img[alt]"
            )?.let {
                if (it.tagName() == "img") it.attr("alt") else it.text()
            }?.trim()?.takeIf(String::isNotBlank)
            if (coverUrl == null || title == null) return@mapNotNull null
            HanimeInfo(
                coverUrl = coverUrl,
                title = title,
                videoCode = videoCode ?: EMPTY_STRING,
                itemType = HanimeInfo.SIMPLIFIED,
            )
        }.distinctBy { "${it.videoCode}|${it.title}|${it.coverUrl}" }
    }

    private fun extractPreviewInfo(parseBody: Element): List<HanimePreview.PreviewInfo> {
        val candidates = linkedSetOf<Element>()
        parseBody.select("div[id]").forEach { element ->
            if (element.id().any(Char::isDigit) &&
                element.selectFirst(
                    ".preview-info-content-padding, .preview-info-cover, [class*=preview-info]"
                ) != null
            ) {
                candidates.add(element)
            }
        }
        parseBody.select(
            ".preview-info-wrapper, .preview-info-item, .preview-item, .preview-card"
        ).forEach { element ->
            if (element.selectFirst("img, h4") != null) candidates.add(element)
        }

        if (candidates.isNotEmpty()) {
            return candidates.mapNotNull { firstPart ->
                parsePreviewInfoItem(
                    firstPart = firstPart,
                    secondPart = findPreviewDetailSibling(firstPart),
                )
            }.distinctBy { it.videoCode ?: "${it.title}|${it.videoTitle}" }
        }

        val directChildren = parseBody.select("div[class=content-padding] > div")
        if (directChildren.isEmpty()) return emptyList()
        return directChildren.chunked(2).mapNotNull { pair ->
            parsePreviewInfoItem(
                firstPart = pair.getOrNull(0) ?: return@mapNotNull null,
                secondPart = pair.getOrNull(1),
            )
        }
    }

    private fun findPreviewDetailSibling(firstPart: Element): Element? {
        if (firstPart.selectFirst(".single-video-tag, .preview-image-modal-trigger") != null) {
            return firstPart
        }
        val siblings = firstPart.parent()?.children().orEmpty()
        val index = siblings.indexOf(firstPart)
        return siblings.drop(index + 1).firstOrNull {
            it.selectFirst(
                ".single-video-tag, .preview-image-modal-trigger, .preview-tags, h5"
            ) != null
        }
    }

    private fun parsePreviewInfoItem(
        firstPart: Element,
        secondPart: Element?,
    ): HanimePreview.PreviewInfo? {
        val content = firstPart.selectFirst(".preview-info-content-padding") ?: firstPart
        val videoCodeFromId = Regex("""\d+""").find(firstPart.id())?.value
        val videoCodeFromLink = firstPart.selectFirst("a[href*=watch]")?.let {
            it.absUrl("href").ifBlank { it.attr("href") }
        }?.toPreviewVideoCode()
        val title = firstPart.selectFirst("h4")?.text()?.trim()
            ?: firstPart.selectFirst("img")?.attr("alt")?.trim()
        val videoTitle = content.selectFirst("h4")?.text()?.trim() ?: title
        val coverUrl = firstPart.selectFirst(
            ".preview-info-cover img, img[class*=cover], img"
        )?.let { image ->
            image.absUrl("src").ifBlank { image.attr("src") }
        }?.takeIf(String::isNotBlank)
        val brand = content.selectFirst("h5 a, a[href*=brand]")?.text()?.trim()
        val releaseDate = content.select("h5, [class*=date]")
            .map { it.ownText().trim().ifBlank { it.text().trim() } }
            .firstOrNull { text ->
                text.any(Char::isDigit) &&
                    (text.contains('/') || text.contains('-') || text.contains('年'))
            }
        val detailScope = secondPart ?: firstPart
        val introduction = detailScope.selectFirst(".preview-introduction, .preview-description")
            ?.text()?.trim()?.takeIf(String::isNotBlank)
            ?: detailScope.select("h5, p").firstOrNull { paragraph ->
                paragraph.selectFirst("a") == null &&
                    paragraph.text().trim() != brand &&
                    paragraph.text().none { it in "0123456789" }
            }?.text()?.trim()?.takeIf(String::isNotBlank)
        val tags = detailScope.select(
            ".single-video-tag a, .preview-tags a, a[href*=genre]"
        ).map { it.text().trim() }.filter(String::isNotBlank).distinct()
        val relatedPics = detailScope.select(
            "img.preview-image-modal-trigger, img[class*=preview-image], [data-preview-image] img"
        ).mapNotNull { image ->
            image.absUrl("src").ifBlank { image.attr("src") }.takeIf(String::isNotBlank)
        }.distinct()

        if (title == null && videoTitle == null && coverUrl == null) return null
        return HanimePreview.PreviewInfo(
            title = title,
            videoTitle = videoTitle,
            coverUrl = coverUrl,
            introduction = introduction,
            brand = brand,
            releaseDate = releaseDate,
            videoCode = videoCodeFromId ?: videoCodeFromLink,
            tags = tags,
            relatedPicsUrl = relatedPics,
        )
    }

    private fun String.toPreviewVideoCode(): String? {
        return Regex("""[?&]v=(\d+)""").find(this)?.groupValues?.getOrNull(1)
            ?: runCatching { toVideoCode() }.getOrNull()
    }

    /**
     * 将“新番预告”搜索结果转换为预告页使用的数据。
     *
     * 搜索页只提供封面、标题、视频代码和发布日期；其余字段在卡片展示时
     * 再从视频详情页补全。
     */
    fun hanimePreviewFromSearch(list: List<HanimeInfo>): HanimePreview {
        return HanimePreview(
            headerPicUrl = list.firstOrNull()?.coverUrl,
            hasPrevious = false,
            hasNext = false,
            latestHanime = list,
            previewInfo = list.map { it.toPreviewInfo() },
        )
    }

    private fun HanimeInfo.toPreviewInfo(): HanimePreview.PreviewInfo {
        return HanimePreview.PreviewInfo(
            title = null,
            videoTitle = title,
            coverUrl = coverUrl,
            introduction = null,
            brand = currentArtist?.takeIf(String::isNotBlank),
            releaseDate = uploadTime,
            videoCode = videoCode,
            tags = emptyList(),
            relatedPicsUrl = emptyList(),
        )
    }

    fun myListItems(body: String): PageLoadingState<MyListItems<HanimeInfo>> {
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value")
        val desc = parseBody.getElementById("playlist-show-description")?.ownText()
        val allHanimeClass = parseBody.getElementsByClass("horizontal-row").firstOrNull()
        val myListHanimeList = allHanimeClass.extractHanimeInfo("div[class^=user-tab-item-wrapper]")

        return PageLoadingState.Success(
            MyListItems(
                myListHanimeList,
                desc = desc,
                csrfToken = csrfToken
            )
        )
    }

    fun myPlayListItems(body: String): PageLoadingState<MyListItems<HanimeInfo>> {
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value")
        val desc = parseBody.select("p.playlist-description").first()?.text()
        val allHanimeClass = parseBody.getElementsByClass("playlist-video-list").firstOrNull()
        val myListHanimeList = allHanimeClass.extractHanimeInfo("div[class^=user-tab-item-wrapper]")

        return PageLoadingState.Success(
            MyListItems(
                myListHanimeList,
                desc = desc,
                csrfToken = csrfToken
            )
        )
    }

    fun onlineWatchHistoryItems(body: String): PageLoadingState<MyListItems<HanimeInfo>> {
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value")
        val allHanimeClass = parseBody.getElementsByClass("horizontal-row").firstOrNull()
        val items = allHanimeClass.extractHanimeInfo("div[class^=user-tab-item-wrapper]")
        return if (items.isEmpty()) {
            PageLoadingState.NoMoreData
        } else {
            PageLoadingState.Success(MyListItems(items, csrfToken = csrfToken))
        }
    }

    fun userAccountPage(
        body: String,
        fallbackUserId: String? = null,
    ): WebsiteState<UserAccount> {
        val parseBody = Jsoup.parse(body).body()
        extractFormError(parseBody)?.let { errorMessage ->
            return WebsiteState.Error(IllegalStateException(errorMessage))
        }

        val csrfToken = parseBody.selectFirst("meta[name=csrf-token]")?.attr("content")
            ?: parseBody.selectFirst("input[name=_token]")?.attr("value")
        val avatarElement = parseBody.selectFirst("img#playlist-avatar")
            ?: parseBody.selectFirst("#user-photo-wrapper img")
            ?: parseBody.selectFirst(".profile-avatar-wrapper img")
            ?: parseBody.selectFirst("img.profile-avatar")
        val avatarUrl = avatarElement?.let { element ->
            element.absUrl("src").ifBlank { element.attr("src") }
        }.orEmpty()
        val username = (
            parseBody.selectFirst("input[name=name]")?.attr("value")?.trim()?.takeIf { it.isNotEmpty() }
                ?: parseBody.selectFirst(".profile-display-name")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: parseBody.selectFirst("#user-modal-name")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ).throwIfParseNull(Parser::userAccountPage.name, "username")
        val email = parseBody.selectFirst("input[name=email]")?.attr("value")?.trim()
            ?: parseBody.selectFirst("input[type=email]")?.attr("value")?.trim()
            ?: ""
        val userIdText = parseBody.selectFirst("div.profile-sub-stats-id")?.text()
            ?: parseBody.selectFirst("a[href*=/user/]")?.attr("href")
        val userId = userIdText?.let { Regex("""\d+""").find(it)?.value }
            ?: fallbackUserId?.takeIf { it.isNotBlank() }
            .throwIfParseNull(Parser::userAccountPage.name, "userId")
        val joinedLabel = parseBody.selectFirst("#user-modal-created")?.text()?.trim()
        val statsText = parseBody.selectFirst("div.profile-sub-stats-new-line")?.text().orEmpty()
        val statNumbers = Regex("""\d+""").findAll(statsText)
            .mapNotNull { it.value.toIntOrNull() }
            .toList()

        return WebsiteState.Success(
            UserAccount(
                csrfToken = csrfToken,
                avatarUrl = avatarUrl,
                username = username,
                email = email,
                userId = userId,
                joinedLabel = joinedLabel,
                subscriberCount = statNumbers.getOrElse(0) { 0 },
                videoCount = statNumbers.getOrElse(1) { 0 },
            )
        )
    }

    fun creatorUploadedItems(body: String): PageLoadingState<MyListItems<HanimeInfo>> {
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value")
        val allHanimeClass = parseBody.getElementsByClass("horizontal-row").firstOrNull()
        val items = allHanimeClass.extractHanimeInfo("div[class^=user-tab-item-wrapper]")
        return if (items.isEmpty()) {
            PageLoadingState.NoMoreData
        } else {
            PageLoadingState.Success(MyListItems(items, csrfToken = csrfToken))
        }
    }

    fun creatorUploadingItems(body: String): PageLoadingState<MyListItems<CreatorUploadingItem>> {
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value")
        val wrappers = parseBody.select("div.user-tab-item-wrapper")
        if (wrappers.isEmpty()) return PageLoadingState.NoMoreData

        val items = wrappers.mapNotNull { wrapper ->
            val card = wrapper.selectFirst("div.video-item-container") ?: return@mapNotNull null
            val link = card.selectFirst("a.video-link") ?: return@mapNotNull null
            val title = card.selectFirst("div.title")?.text()?.trim() ?: return@mapNotNull null
            val coverUrl = card.selectFirst("img.main-thumb")?.absUrl("src")?.ifBlank {
                card.selectFirst("img.main-thumb")?.attr("src")
            } ?: return@mapNotNull null
            val duration = card.selectFirst("div.duration")?.text()?.trim()
            val subtitleText = card.selectFirst("div.subtitle a")?.text()?.trim().orEmpty()
            val artist = subtitleText.substringBefore("•").trim().ifBlank { null }
            val uploadTime = subtitleText.substringAfter("•", "").trim().ifBlank { null }
            val remoteVideoUrl = link.attr("href")
            val reviewStatus = card.selectFirst("div.stats-container div.stat-item")?.text()?.trim()
                ?: return@mapNotNull null
            val itemId = wrapper.id().substringAfterLast("-").ifBlank { title }

            CreatorUploadingItem(
                title = title,
                coverUrl = coverUrl,
                videoCode = itemId,
                duration = duration,
                currentArtist = artist,
                uploadTime = uploadTime,
                remoteVideoUrl = remoteVideoUrl,
                reviewStatus = reviewStatus,
            )
        }

        return if (items.isEmpty()) {
            PageLoadingState.NoMoreData
        } else {
            PageLoadingState.Success(MyListItems(items, csrfToken = csrfToken))
        }
    }

    private fun extractFormError(parseBody: Element): String? {
        val selectors = listOf(
            ".alert-danger",
            ".invalid-feedback",
            ".text-danger",
            ".help-block",
            ".error-message",
        )
        selectors.forEach { selector ->
            parseBody.select(selector)
                .map { it.text().trim() }
                .firstOrNull { it.isNotBlank() }
                ?.let { return it }
        }
        return null
    }


    fun playlists(body: String): WebsiteState<Playlists> {
        val parseBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value")
        val lists = parseBody.getElementsByClass("user-tab-item-wrapper")
        val playlists = mutableListOf<Playlists.Playlist>()
        lists.forEach {
            val listCode = it.selectFirst("a[class=video-link]")?.absUrl("href")?.substringAfter('=')
                .throwIfParseNull(Parser::playlists.name, "listCode")
            val listTitle = it.selectFirst("div[class=title]")?.ownText()
                .throwIfParseNull(Parser::playlists.name, "listTitle")
            val listTotal = it.selectFirst("div[class=stat-item]")?.text()
            val formatedTotal = listTotal?.filter { char -> char.isDigit() }?.toIntOrNull() ?: -1
            val coverUrl = it.select("img[class=main-thumb]").first()?.attr("src")
            playlists += Playlists.Playlist(
                listCode = listCode, title = listTitle, total = formatedTotal, coverUrl = coverUrl
            )
        }
        return WebsiteState.Success(Playlists(playlists = playlists, csrfToken = csrfToken))
    }

    @SuppressLint("BuildListAdds")
    fun comments(body: String): WebsiteState<VideoComments> {
        val payload = parseJsonPayload(body)
        val commentBody = payload.extractHtml("comments", "data") ?: body
        val parseBody = Jsoup.parse(commentBody).body()
        val rawBody = Jsoup.parse(body).body()
        val csrfToken = parseBody.selectFirst("input[name=_token]")?.attr("value")
            ?: rawBody.selectFirst("input[name=_token]")?.attr("value")
            ?: payload?.optString("csrfToken")?.takeIf(String::isNotBlank)
            ?: payload?.optString("_token")?.takeIf(String::isNotBlank)
        val currentUserId = parseBody.selectFirst("input[name=comment-user-id]")?.attr("value")
            ?: rawBody.selectFirst("input[name=comment-user-id]")?.attr("value")
            ?: payload?.optString("currentUserId")?.takeIf(String::isNotBlank)
            ?: payload?.optString("commentUserId")?.takeIf(String::isNotBlank)

        val commentScope = parseBody.getElementById("comment-start") ?: parseBody
        val commentList = findCommentContainers(commentScope).mapNotNull { child ->
            parseCommentContainer(child, isChildComment = false)
        }.toMutableList()
        return WebsiteState.Success(
            VideoComments(
                commentList,
                currentUserId,
                csrfToken
            )
        )
    }

    fun commentReply(body: String): WebsiteState<VideoComments> {
        val payload = parseJsonPayload(body)
        val replyBody = payload.extractHtml("replies", "comments", "data") ?: body
        val parseBody = Jsoup.parse(replyBody).body()
        val replyScope = parseBody.selectFirst("div[id^=reply-start]") ?: parseBody
        val replyList = findCommentContainers(replyScope).mapNotNull { child ->
            parseCommentContainer(child, isChildComment = true)
        }.toMutableList()
        return WebsiteState.Success(VideoComments(replyList))
    }

    private fun parseJsonPayload(body: String): JSONObject? {
        val trimmed = body.trimStart()
        if (trimmed.startsWith("<")) return null
        return runCatching { JSONObject(body) }.getOrNull()
    }

    private fun JSONObject?.extractHtml(vararg keys: String): String? {
        this ?: return null
        val pending = mutableListOf<Any?>()
        keys.forEach { pending += opt(it) }
        pending += opt("data")
        var index = 0
        while (index < pending.size) {
            when (val value = pending[index++]) {
                is String -> if (value.contains('<')) return value
                is JSONObject -> {
                    listOf("html", "content", "comments", "replies", "data").forEach {
                        pending += value.opt(it)
                    }
                }
                is org.json.JSONArray -> {
                    for (i in 0 until value.length()) {
                        pending += value.opt(i)
                    }
                }
            }
        }
        return null
    }

    private fun findCommentContainers(scope: Element): List<Element> {
        val identitySelector = buildString {
            append(".comment-like-form-wrapper")
            append(", input[name=foreign_id]")
            append(", div[class*=load-replies-btn]")
            append(", div[id^=reply-section-wrapper]")
        }
        val structural = linkedSetOf<Element>()
        scope.select("$identitySelector, .comment-index-text").forEach { marker ->
            var candidate = marker.parent()
            while (candidate != null && candidate !== scope) {
                if (candidate.ownCommentTexts().size >= 2 &&
                    candidate.selectFirst("img") != null &&
                    candidate.selectFirst(identitySelector) != null
                ) {
                    structural.add(candidate)
                    break
                }
                candidate = candidate.parent()
            }
        }
        if (structural.isNotEmpty()) return structural.toList()

        // 兼容旧版：一条评论可能由连续的 2~4 个顶层节点组成。不能固定按 4 或 2 分段，
        // 否则站点插入新节点后，后续评论会全部错位或消失。
        val groups = mutableListOf<Element>()
        var current = Element("div")
        fun finishCurrent() {
            if (current.ownCommentTexts().size >= 2) {
                groups.add(current)
            }
            current = Element("div")
        }
        scope.children().forEach { child ->
            val childHasText = child.ownCommentTexts().isNotEmpty()
            val childLooksLikeAvatar = child.selectFirst(
                "img.img-circle, img[class*=avatar], [class*=avatar] img, a > img"
            ) != null
            val isTail = child.isCommentTailElement()
            if (current.ownCommentTexts().size >= 2 && !isTail &&
                (childHasText || childLooksLikeAvatar)
            ) {
                finishCurrent()
            }
            current.appendChild(child.clone())
        }
        finishCurrent()
        return groups
    }

    private fun Element.ownCommentTexts(): List<Element> {
        return select(".comment-index-text").filter { text ->
            var parent = text.parent()
            while (parent != null && parent !== this) {
                if (parent.isCommentTailElement()) return@filter false
                parent = parent.parent()
            }
            true
        }
    }

    private fun Element.isCommentTailElement(): Boolean {
        val elementId = id()
        val className = className()
        return elementId.startsWith("comment-reply") ||
            elementId.startsWith("reply-section-wrapper") ||
            elementId.startsWith("reply-start") ||
            className.contains("load-replies-btn") ||
            className.contains("comment-reply") ||
            className.contains("reply-section") ||
            className.contains("comment-reply-ajax-loading")
    }

    private fun parseCommentContainer(
        child: Element,
        isChildComment: Boolean,
    ): VideoComments.VideoComment? {
        val textElements = child.ownCommentTexts()
        val nameAndDateClass = textElements.firstOrNull()
        val content = textElements.getOrNull(1)?.text()?.trim().orEmpty()
        if (content.isBlank()) {
            return null
        }

        val avatarUrl = child.selectFirst(
            "img.img-circle, img[class*=avatar], [class*=avatar] img, img"
        )?.let { image ->
            image.absUrl("src").ifBlank { image.attr("src") }
        }.orEmpty()
        val username = (
            nameAndDateClass?.selectFirst("a[href*=/user/]")?.text()
                ?: nameAndDateClass?.selectFirst("a")?.text()
                ?: nameAndDateClass?.ownText()
            )?.trim().orEmpty()
        val date = nameAndDateClass?.select("span")
            ?.map { it.ownText().trim().ifBlank { it.text().trim() } }
            ?.firstOrNull(String::isNotBlank)
            .orEmpty()

        val loadRepliesButton = child.selectFirst("div[class*=load-replies-btn]")
        val replyCount = loadRepliesButton?.text()
            ?.let { Regex("""\d+""").find(it)?.value?.toIntOrNull() }
        val hasMoreReplies = loadRepliesButton != null &&
            (replyCount == null || replyCount > 0)

        val replySectionId = child.selectFirst(
            "div[id^=reply-section-wrapper], div[id^=comment-reply-wrapper]"
        )?.id()
        val idFromWrapper = replySectionId?.substringAfterLast("-")
        val idFromButton = loadRepliesButton?.let {
            it.attr("data-commentid").ifBlank { it.attr("data-comment-id") }
        }?.takeIf(String::isNotBlank)
        val idFromReplyButton = child.selectFirst(".comment-reply-btn")?.let {
            it.attr("data-comment-id").ifBlank { it.attr("data-commentid") }
        }?.takeIf(String::isNotBlank)
        val commentId = sequenceOf(idFromWrapper, idFromButton, idFromReplyButton)
            .filterNotNull()
            .firstOrNull()

        val reportButton = child.selectFirst("span.report-btn, [data-reportable-id]")
        val reportableId = reportButton?.attr("data-reportable-id")?.takeIf(String::isNotBlank)
        val reportableType =
            reportButton?.attr("data-reportable-type")?.takeIf(String::isNotBlank)

        val foreignId = child.inputValue("foreign_id")
        val likesCount = child.inputValue("comment-likes-count")?.toIntOrNull()
        val likesSum = child.inputValue("comment-likes-sum")?.toIntOrNull()
        val post = VideoComments.VideoComment.POST(
            foreignId = foreignId ?: commentId ?: reportableId,
            isPositive = child.inputValue("is_positive") == "1",
            likeUserId = child.inputValue("comment-like-user-id"),
            commentLikesCount = likesCount,
            commentLikesSum = likesSum,
            likeCommentStatus = child.inputValue("like-comment-status") == "1",
            unlikeCommentStatus = child.inputValue("unlike-comment-status") == "1",
        )
        return VideoComments.VideoComment(
            avatar = avatarUrl,
            username = username,
            date = date,
            content = content,
            thumbUp = likesCount,
            thumbDown = if (likesCount != null && likesSum != null) {
                (likesCount - likesSum).coerceAtLeast(0)
            } else {
                null
            },
            isChildComment = isChildComment,
            hasMoreReplies = !isChildComment && hasMoreReplies,
            replyCount = if (isChildComment) 0 else replyCount,
            id = if (isChildComment) null else (commentId ?: reportableId),
            post = post,
            redirectUrl = "",
            reportableId = reportableId,
            reportableType = reportableType,
        )
    }

    private fun Element.inputValue(name: String): String? {
        return selectFirst("input[name=$name]")?.attr("value")?.takeIf(String::isNotBlank)
    }

    fun reportCommentResponse(body: String): WebsiteState<String> {
        // 暂时无法判断是否举报成功
        return WebsiteState.Success("已成功檢舉該則評論，我們會儘快處理您的檢舉。")
//        return if (body.contains("已成功檢舉該則評論")) {
//            WebsiteState.Success("已成功檢舉該則評論，我們會儘快處理您的檢舉。")
//        } else {
//            val doc = Jsoup.parse(body)
//            val msg = doc.select("#error").text()
//            if (msg.contains("已成功檢舉")) {
//                WebsiteState.Success(msg)
//            } else {
//                WebsiteState.Error(Throwable("举报失败或未检测到成功提示"))
//            }
//        }
    }

    fun getMySubscriptions(body: String): WebsiteState<MySubscriptions> {
        val parseBody = Jsoup.parse(body).body()
        val maxPage = parseMaxPage(parseBody)
        Log.i("getMySubscriptions", "MaxPageList=$maxPage")
        val subscriptionsRoot = parseBody.selectFirst("div.subscriptions-nav")
            ?: return WebsiteState.Error(IllegalStateException("找不到 subscriptions-nav"))
        val subscriptionsVideosRoot = parseBody.selectFirst("div.content-padding-new")
            ?: return WebsiteState.Error(IllegalStateException("找不到 subscriptionsVideosRoot"))

        // 解析订阅作者
        val artists = subscriptionsRoot.select("div.subscriptions-artist-card").mapNotNull { card ->
            try {
                val imgs = card.select("img")
                val avatarSrc = imgs.getOrNull(1)?.absUrl("src") ?: return@mapNotNull null
                val artistName = card.selectFirst("div.card-mobile-title")?.text()?.trim()
                    ?: return@mapNotNull null

                SubscriptionItem(
                    artistName = artistName,
                    avatar = avatarSrc
                )
            } catch (_: Exception) {
                null
            }
        }

        // 解析订阅视频
        val videos = subscriptionsVideosRoot.select("div[class^=video-item-container]")
            .mapNotNull { videoCard ->
                try {
                    val link =
                        videoCard.selectFirst("a[class^=video-link]")?.absUrl("href") ?: return@mapNotNull null
                    val videoCode = Regex("""watch\?v=(\d+)""").find(link)?.groupValues?.get(1)
                        ?: return@mapNotNull null
                    val coverUrl = videoCard.select("img[class^=main-thumb]").getOrNull(0)?.absUrl("src") ?: return@mapNotNull null
                    val title = videoCard.attr("title").trim()
                    val durationAndViews = videoCard.select("div[class^=thumb-container]")
                    val duration = durationAndViews.select("div[class^=duration]").text()
                    val views = durationAndViews.select("div[class^=stat-item]").getOrNull(1)?.text()
                    val artistAndUploadTime = videoCard.select("div.subtitle a").text().trim()
                    var artist = ""
                    var uploadTime = ""
                    if (artistAndUploadTime.contains("•")) {
                        val parts = artistAndUploadTime.split("•").map { it.trim() }
                        artist = parts[0].trim()
                        uploadTime = parts[1].trim()
                    }
                    val infoBoxes = videoCard.selectFirst(".stats-container .stat-item")
                    val reviews = infoBoxes?.ownText()?.trim() ?: ""

                    SubscriptionVideosItem(
                        title = title,
                        coverUrl = coverUrl,
                        videoCode = videoCode,
                        duration = duration,
                        views = views,
                        reviews = reviews,
                        currentArtist = artist,
                        uploadTime = uploadTime
                    )
                } catch (_: Exception) {
                    null
                }
            }

        return WebsiteState.Success(
            MySubscriptions(
                subscriptions = artists,
                subscriptionsVideos = videos,
                maxPage = maxPage
            )
        )
    }

    private fun parseMaxPage(parseBody: Element): Int {
        return parseBody
            .select("ul.pagination")
            .lastOrNull()
            ?.select("a.page-link[href]")
            ?.mapNotNull {
                Regex("""\?page=(\d+)""").find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
            }
            ?.maxOrNull() ?: 1
    }

    /**
     * 這個網站的網頁結構真的很奇怪，所以我寫了一個 forEachStep2 來處理
     */
    private inline fun Elements.forEachStep2(action: (Element) -> Unit) {
        for (i in 0 until size step 2) {
            action(get(i))
        }
    }

    /**
     * 得到 Element 的 child，如果 index 超出範圍，就返回 null
     */
    private fun Element.childOrNull(index: Int): Element? {
        return try {
            child(index)
        } catch (_: IndexOutOfBoundsException) {
            null
        }
    }

    /**
     * 基本都是必需的參數，所以如果是 null，就直接丟出 [ParseException]
     *
     * @param funcName 這個參數是在哪個函數中被使用的
     * @param varName 這個參數的名稱
     * @return 如果 [this] 不是 null，就回傳 [this]
     * @throws ParseException 如果 [this] 是 null，就丟出 [ParseException]
     */
    private fun <T> T?.throwIfParseNull(funcName: String, varName: String): T = this
        ?: throw ParseException(funcName, varName)

    /**
     * 如果 [this] 是 null，就在 logcat 中顯示訊息
     *
     * @param funcName 這個參數是在哪個函數中被使用的
     * @param varName 這個參數的名稱
     * @return 回傳 [this]
     */
    private fun <T> T?.logIfParseNull(
        funcName: String, varName: String, loginNeeded: Boolean = false,
    ): T? = also {
        if (it == null) {
            if (loginNeeded) {
                if (isAlreadyLogin) {
                    Log.d("Parse::$funcName", "[$varName] is null. 而且處於登入狀態，這有點不正常")
                }
            } else {
                Log.d("Parse::$funcName", "[$varName] is null. 這有點不正常")
            }
        }
    }
}

/**
 * 读取 `<source>` 的真实视频地址。
 *
 * 新版页面将地址放在 data-src，旧页面只提供 src；data-src 存在时以它为准。
 */
internal fun Element.videoSourceUrl(): String {
    val lazyUrl = absUrl("data-src").ifBlank { attr("data-src") }
    if (lazyUrl.isNotBlank()) return lazyUrl
    return absUrl("src").ifBlank { attr("src") }
}
