package com.javlib.forum.data.model

data class ForumBoard(
    val id: Int,
    val name: String,
    val description: String,
    val topicsCount: String,
    val postsCount: String,
    val lastPostTime: String
)

data class ForumTopic(
    val id: Int,
    val boardId: Int,
    val title: String,
    val author: String,
    val postsCount: String,
    val createdAt: String,
    val lastPostAt: String,
    val pinnedLevel: Int = 0 // 0 = normal, 1 = sticky, 2 = top sticky
)

data class TopicListPage(
    val boardId: Int,
    val boardName: String,
    val topics: List<ForumTopic>,
    val currentPage: Int,
    val totalPages: Int,
    val hasNextPage: Boolean
)

sealed class PostBlock {
    data class Text(val content: String) : PostBlock()
    data class Quote(val header: String, val content: String) : PostBlock()
    data class Image(val url: String) : PostBlock()
    data class Hidden(val content: String) : PostBlock()
    data class Link(val url: String) : PostBlock()
}

data class ForumPost(
    val id: String,
    val floor: Int,
    val author: String,
    val authorUrl: String,
    val flagCode: String,
    val blocks: List<PostBlock>,
    val rawPlainText: String,
    val signature: String,
    val timestamp: String,
    val originalBbcode: String? = null
)

data class TopicDetailPage(
    val topicId: Int,
    val title: String,
    val boardId: Int,
    val boardName: String,
    val posts: List<ForumPost>,
    val currentPage: Int,
    val totalPages: Int,
    val hasNextPage: Boolean,
    val jsPostId: String = "",
    val replyTitle: String = "",
    val opAuthor: String = ""
)

data class PrivateMessage(
    val id: String,
    val senderOrRecipient: String,
    val subject: String,
    val date: String,
    val unread: Boolean,
    val url: String
)

data class PrivateMessageDetail(
    val id: String,
    val senderOrRecipient: String,
    val subject: String,
    val date: String,
    val body: String,
    val isOutbox: Boolean,
    val url: String
)

data class UserProfile(
    val loggedIn: Boolean = false,
    val username: String = "未登录",
    val region: String = "点击登录并同步 Cookie",
    val summary: String = ""
)

data class SocialUserItem(
    val username: String,
    val subtitle: String = "",
    val profileUrl: String = "",
    val checkboxName: String = "",
    val checkboxValue: String = ""
)

data class FavUsersPage(
    val users: List<SocialUserItem>,
    val removeFormAction: String,
    val hiddenFields: Map<String, String>
)

data class SignaturePage(
    val currentSignature: String,
    val formAction: String,
    val fieldName: String,
    val hiddenFields: Map<String, String>,
    val maxLength: Int = 500
)

data class BlacklistPage(
    val users: List<SocialUserItem>,
    val addFormAction: String,
    val addFieldName: String,
    val addHiddenFields: Map<String, String>,
    val removeFormAction: String,
    val removeHiddenFields: Map<String, String>
)

data class CommentedItem(
    val id: String,
    val title: String,
    val timestamp: String,
    val url: String
)

data class CommentedListPage(
    val items: List<CommentedItem>,
    val currentPage: Int,
    val totalPages: Int,
    val hasNextPage: Boolean
)

data class SavedTopicRecord(
    val topicId: Int,
    val boardId: Int,
    val boardName: String,
    val title: String,
    val author: String = "",
    val lastPage: Int = 1,
    val updatedAt: Long = System.currentTimeMillis(),
    val lastKnownTotalPages: Int = 1,
    val lastKnownPostCount: Int = 0,
    val latestTotalPages: Int = 0,
    val latestPostCount: Int = 0,
    val hasUpdate: Boolean = false
)

data class UserPublicProfile(
    val username: String,
    val location: String = "",
    val bio: String = "",
    val signature: String = "",
    val postsCountLabel: String = "",
    val statsBadges: List<String> = emptyList(),
    val isFollowed: Boolean = false,
    val isBlocked: Boolean = false
)

data class UserPostItem(
    val id: String,
    val targetTitle: String,
    val targetUrl: String,
    val excerpt: String,
    val timestamp: String,
    val flagCode: String = "",
    val missingTitleTopicId: Int? = null
)

data class UserPostsPage(
    val username: String,
    val items: List<UserPostItem>,
    val currentPage: Int,
    val totalPages: Int,
    val hasNextPage: Boolean
)

data class MirrorOption(
    val host: String,
    val label: String
)

val DefaultMirrors = listOf(
    MirrorOption("www.f101w.com", "默认高速镜像"),
    MirrorOption("www.javlibrary.com", "官方主站"),
    MirrorOption("www.b61u.com", "备用镜像")
)

val DefaultBoards = listOf(
    ForumBoard(11, "一般话题", "不知道要贴哪里？这边就对了。", "54,942", "344,476", ""),
    ForumBoard(12, "许愿池", "在找寻什么吗？在这边提供相关讯息吧！请保持礼貌。", "19,497", "37,724", ""),
    ForumBoard(16, "错误回报", "发现错误吗？翻译错误？情报不足？请在这边回报！", "3,197", "3,798", ""),
    ForumBoard(10, "公告与更新", "站务相关公告与最新镜像域名通知。", "374", "973", "")
)
