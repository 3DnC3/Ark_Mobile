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
)

data class ChatMessage(
    val sender: MessageSender,
    var text: String,
    var imagePath: String? = null,
    val timestamp: String = "",
    var sourceLinks: List<SourceLink> = emptyList(),
    /** Article the attached picture was retrieved from (photo tap target). */
    var imageLink: SourceLink? = null,
)
