package com.example.arkmobile

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

data class MenuItem(
    val id: String,
    @param:StringRes val titleResId: Int,
    @param:DrawableRes val iconResId: Int,
    val tintIcon: Boolean = true,
)
