package com.example.arkmobile

enum class MessageSender {
    USER,
    AI
}

data class ChatMessage(
    val sender: MessageSender,
    var text: String,
    val imagePath: String? = null,
    val timestamp: String = "",
)
