
package com.example.arkmobile.shared

sealed interface Screen {
    data object Home : Screen
    data class Chat(val identify: Boolean) : Screen
    data object Comms : Screen
    data object CommsNode : Screen
    data object CommsThread : Screen
    data object Maps : Screen
    data object Tools : Screen
    data object Calculator : Screen
    data object FieldGauge : Screen
    data class Gauge(val tool: String) : Screen
    data object Notepad : Screen
    data class NoteEditor(val id: String) : Screen
    data object Locker : Screen
    data class LockerCategory(val name: String) : Screen
    data object LockerHousehold : Screen
    data object Library : Screen
    data object LibraryFiles : Screen
    data object Import : Screen
    data object Download : Screen
    data object Settings : Screen
    data object Storage : Screen
    data object Privacy : Screen
    data object ImportSettings : Screen
    data object Display : Screen
    data object AiInfo : Screen
    data object Diagnostics : Screen
    data object About : Screen
    data object Bible : Screen
    data object PlantCamera : Screen
    data object NotePhoto : Screen
}

fun screenForHomeId(id: String): Screen? = when (id) {
    "ai_chat" -> Screen.Chat(identify = false)
    "identify" -> Screen.Chat(identify = true)
    "comms" -> Screen.Comms
    "offline_maps" -> Screen.Maps
    "tools" -> Screen.Tools
    "locker" -> Screen.Locker
    "my_library" -> Screen.Library
    "download_center" -> Screen.Download
    "settings" -> Screen.Settings
    "BIBLE" -> Screen.Bible
    else -> null
}

fun pushScreen(stack: List<Screen>, screen: Screen): List<Screen> = stack + screen

fun popScreen(stack: List<Screen>): List<Screen> =
    if (stack.size <= 1) stack else stack.dropLast(1)
