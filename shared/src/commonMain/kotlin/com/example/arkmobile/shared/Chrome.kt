package com.example.arkmobile.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.ic_back
import com.example.arkmobile.shared.generated.resources.ic_chevron_down
import com.example.arkmobile.shared.generated.resources.ic_chevron_right
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
fun ArkHeader(
    title: String,
    onBack: () -> Unit,
    onTitleClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(Res.drawable.ic_back),
            contentDescription = "Back",
            modifier = Modifier.size(44.dp).clickable(onClick = onBack).padding(10.dp),
        )
        Row(
            Modifier.weight(1f).then(
                if (onTitleClick != null) Modifier.clickable(onClick = onTitleClick) else Modifier,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title.uppercase(),
                color = ArkText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.1.em,
            )
            if (onTitleClick != null) {
                Image(
                    painter = painterResource(Res.drawable.ic_chevron_down),
                    contentDescription = null,
                    modifier = Modifier.padding(start = 6.dp).size(20.dp),
                )
            }
        }
        trailing()
    }
}

@Composable
fun ArkPage(
    title: String,
    onBack: () -> Unit,
    onTitleClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(ArkBackground)) {
        ArkHeader(title, onBack, onTitleClick, trailing)
        Box(Modifier.weight(1f).fillMaxWidth(), content = content)
    }
}

@Composable
fun BoxScope.ArkScroll(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
fun SettingsCard(
    title: String,
    subtitle: String,
    icon: DrawableResource? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, ArkStroke, RoundedCornerShape(14.dp))
            .background(ArkCard, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                colorFilter = ColorFilter.tint(ArkAccent),
                modifier = Modifier.padding(end = 16.dp).size(32.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = ArkText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(subtitle, color = ArkMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
        }
        Image(
            painter = painterResource(Res.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.padding(start = 12.dp).size(24.dp),
        )
    }
}

@Composable
fun ArkPicker(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .background(ArkCard, RoundedCornerShape(12.dp))
                .border(1.5.dp, ArkAccent, RoundedCornerShape(12.dp))
                .clickable { open = true }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, color = ArkMuted, fontSize = 12.sp)
                Text(options.getOrElse(selected) { "" }, color = ArkText, fontSize = 16.sp)
            }
            Image(
                painter = painterResource(Res.drawable.ic_chevron_down),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onSelect(index)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
fun ArkTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    singleLine: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        label = label,
        placeholder = placeholder,
        singleLine = singleLine,
        textStyle = textStyle,
        keyboardOptions = keyboardOptions,
        trailingIcon = trailingIcon,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ArkAccent,
            unfocusedBorderColor = ArkAccent,
            disabledBorderColor = ArkStroke,
            focusedContainerColor = ArkCard,
            unfocusedContainerColor = ArkCard,
            disabledContainerColor = ArkCard,
            cursorColor = ArkAccent,
            focusedTextColor = ArkText,
            unfocusedTextColor = ArkText,
            disabledTextColor = ArkMuted,
            focusedLabelColor = ArkAccent,
            unfocusedLabelColor = ArkMuted,
            focusedPlaceholderColor = ArkMuted,
            unfocusedPlaceholderColor = ArkMuted,
        ),
    )
}

fun Modifier.displayGrade(redFilter: Boolean, brightness: Float): Modifier {
    val level = brightness.coerceIn(0.02f, 1f)
    if (!redFilter && level >= 0.999f) return this
    val matrix = if (redFilter) {
        val gain = 1.08f * level
        val crush = -16f * level
        ColorMatrix(
            floatArrayOf(
                0.299f * gain, 0.587f * gain, 0.114f * gain, 0f, crush,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    } else {
        ColorMatrix(
            floatArrayOf(
                level, 0f, 0f, 0f, 0f,
                0f, level, 0f, 0f, 0f,
                0f, 0f, level, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }
    return graphicsLayer(colorFilter = ColorFilter.colorMatrix(matrix))
}
