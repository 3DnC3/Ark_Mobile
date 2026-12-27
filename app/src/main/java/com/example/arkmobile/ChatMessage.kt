package com.example.arkmobile

enum class MessageSender {
    USER,
    AI
}

/** What kind of library location a [SourceLink] opens. */
enum class SourceLinkKind {
    ZIM_ARTICLE,
    DOCUMENT,
    BIBLE,
}

/**
 * A clickable citation inside a chat message: [label] appears in the
 * message text and opens [target] in the matching reader.
 * ZIM_ARTICLE targets are "<relativeZimPath>|<articlePath>",
 * DOCUMENT targets are library-relative paths, BIBLE targets are
 * "<translation>:<bookId>:<chapter>:<verse>".
 */
data class SourceLink(
    val label: String,
    val kind: SourceLinkKind,
    val target: String,
    /** 1-based document page. Null for a file with no page, a ZIM article, or a Bible verse. */
    val page: Int? = null,
)

data class ChatMessage(
    val sender: MessageSender,
    var text: String,
    var imagePath: String? = null,
    val timestamp: String = "",
    var sourceLinks: List<SourceLink> = emptyList(),
    /** Article the attached picture was retrieved from (photo tap target). */
    var imageLink: SourceLink? = null,
    /**
     * Chat is still searching or revising after the first answer is visible.
     * Not saved in history. Identify leaves this false.
     */
    var stillWorking: Boolean = false,
    /**
     * Text report from the shared vision model for [imagePath].
     * Follow-up questions reuse it so the photograph is not sent again.
     */
    var visionAnalysis: String? = null,
    /**
     * The original answer is already in [text] and the model is now looking
     * for more information in the library. Not saved in history.
     */
    var searchingMoreInfo: Boolean = false,
)
