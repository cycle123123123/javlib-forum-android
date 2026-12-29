package com.javlib.forum.data.model

enum class CatalogSection(
    val label: String,
    val path: String?,
    val hasModeToggle: Boolean,
    val mode1Label: String = "",
    val mode2Label: String = ""
) {
    NEW_COMMENTS("新话题", "vl_update.php", true, "有评论", "全部"),
    NEW_RELEASE("新发行", "vl_newrelease.php", true, "有评论", "全部"),
    NEW_ENTRIES("新加入", "vl_newentries.php", true, "有评论", "全部"),
    MOST_WANTED("最想要", "vl_mostwanted.php", true, "上月", "全部"),
    BEST_RATED("高评价", "vl_bestrated.php", true, "上月", "全部"),
    GENRES("依分类", "genres.php", false),
    STAR_RANKING("演员排行", "star_mostfav.php", false),
    STAR_DIRECTORY("演员名鉴", "star_list.php", false),
    ADVANCED_SEARCH("进阶搜索", null, false)
}

enum class CatalogSearchType(
    val label: String,
    val path: String
) {
    BY_ID("识别码 / 番号", "vl_searchbyid.php")
}

data class VideoItem(
    val videoId: String,
    val code: String,
    val title: String,
    val coverUrl: String
)

data class VideoListPage(
    val items: List<VideoItem>,
    val currentPage: Int,
    val totalPages: Int,
    val hasNextPage: Boolean
)

data class NamedRef(
    val id: String,
    val name: String
)

data class VideoComment(
    val author: String,
    val date: String,
    val content: String,
    val score: String = ""
)

data class PreviewImage(
    val thumbUrl: String,
    val fullUrl: String
)

enum class VideoFavoriteType(val typeCode: Int, val label: String) {
    WANTED(3, "想看"),
    WATCHED(1, "看过"),
    OWNED(2, "拥有")
}

data class VideoUserStatus(
    val wanted: Boolean = false,
    val wantedCount: Int = 0,
    val watched: Boolean = false,
    val watchedCount: Int = 0,
    val owned: Boolean = false,
    val ownedCount: Int = 0,
    val userScore: Int? = null
) {
    fun isMarked(type: VideoFavoriteType): Boolean = when (type) {
        VideoFavoriteType.WANTED -> wanted
        VideoFavoriteType.WATCHED -> watched
        VideoFavoriteType.OWNED -> owned
    }

    fun countOf(type: VideoFavoriteType): Int = when (type) {
        VideoFavoriteType.WANTED -> wantedCount
        VideoFavoriteType.WATCHED -> watchedCount
        VideoFavoriteType.OWNED -> ownedCount
    }

    fun withToggled(type: VideoFavoriteType, marked: Boolean): VideoUserStatus = when (type) {
        VideoFavoriteType.WANTED -> copy(
            wanted = marked,
            wantedCount = (wantedCount + if (marked) 1 else -1).coerceAtLeast(0)
        )
        VideoFavoriteType.WATCHED -> copy(
            watched = marked,
            watchedCount = (watchedCount + if (marked) 1 else -1).coerceAtLeast(0)
        )
        VideoFavoriteType.OWNED -> copy(
            owned = marked,
            ownedCount = (ownedCount + if (marked) 1 else -1).coerceAtLeast(0)
        )
    }
}

data class VideoDetail(
    val videoId: String,
    val code: String,
    val title: String,
    val coverUrl: String,
    val releaseDate: String,
    val lengthMinutes: String,
    val director: NamedRef?,
    val maker: NamedRef?,
    val label: NamedRef?,
    val score: String,
    val genres: List<NamedRef>,
    val cast: List<NamedRef>,
    val reviews: List<VideoComment>,
    val comments: List<VideoComment>,
    val previewImages: List<PreviewImage> = emptyList(),
    val ajaxId: String = "",
    val userStatus: VideoUserStatus = VideoUserStatus()
)

data class GenreGroup(
    val title: String,
    val genres: List<NamedRef>
)

data class SavedVideoRecord(
    val videoId: String,
    val code: String,
    val title: String,
    val coverUrl: String = "",
    val releaseDate: String = "",
    val score: String = "",
    val updatedAt: Long = 0L
)

data class StarItem(
    val starId: String,
    val name: String,
    val rank: Int? = null,
    val avatarUrl: String = ""
)

data class StarListPage(
    val items: List<StarItem>,
    val currentPage: Int,
    val totalPages: Int,
    val hasNextPage: Boolean
)

sealed interface VideoSearchResult {
    data class ListResult(val page: VideoListPage) : VideoSearchResult
    data class DirectDetail(val detail: VideoDetail) : VideoSearchResult
}

sealed interface CatalogListTarget {
    val title: String
    val supportsMode: Boolean

    data class Genre(val genreId: String, val genreName: String) : CatalogListTarget {
        override val title: String get() = genreName
        override val supportsMode: Boolean get() = true
    }

    data class Star(val starId: String, val starName: String) : CatalogListTarget {
        override val title: String get() = starName
        override val supportsMode: Boolean get() = true
    }

    data class Director(val directorId: String, val directorName: String) : CatalogListTarget {
        override val title: String get() = "导演: $directorName"
        override val supportsMode: Boolean get() = true
    }

    data class Maker(val makerId: String, val makerName: String) : CatalogListTarget {
        override val title: String get() = "制作商: $makerName"
        override val supportsMode: Boolean get() = true
    }

    data class Label(val labelId: String, val labelName: String) : CatalogListTarget {
        override val title: String get() = "发行商: $labelName"
        override val supportsMode: Boolean get() = true
    }

    data class Search(val searchType: CatalogSearchType, val keyword: String) : CatalogListTarget {
        override val title: String get() = "${searchType.label}: $keyword"
        override val supportsMode: Boolean get() = false
    }
}
