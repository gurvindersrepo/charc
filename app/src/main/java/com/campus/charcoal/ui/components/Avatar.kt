package com.campus.charcoal.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.ui.theme.AvatarPalette
import com.campus.charcoal.ui.theme.CharcoalTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ContactAvatar(
    initials: String,
    colorIndex: Int,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    connectionState: ConnectionState? = null,
    avatarLocalPath: String? = null
) {
    val bgColor = AvatarPalette[colorIndex.mod(AvatarPalette.size)]
    val borderColor = CharcoalTheme.colors.divider
    val isDark = CharcoalTheme.colors.isDark
    val textColor = if (isDark) Color(0xFFE3E8E6) else Color(0xFFF3F6F5)

    val loadedBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = avatarLocalPath,
        key2 = avatarLocalPath?.let { runCatching { File(it).lastModified() }.getOrNull() }
    ) {
        value = if (avatarLocalPath.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(avatarLocalPath)
                    if (!file.exists()) return@runCatching null
                    BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor)
                .border(width = 1.dp, color = borderColor.copy(alpha = 0.65f), shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            val bitmap = loadedBitmap
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "Profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = initials.take(2).uppercase(),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = (size.value * 0.34f).sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.5.sp
                    ),
                    color = textColor
                )
            }
        }

        if (connectionState != null && connectionState != ConnectionState.OFFLINE) {
            val dotSize = (size * 0.25f).coerceIn(9.dp, 13.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 1.dp, y = 1.dp)
                    .size(dotSize + 3.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                ConnectionDot(state = connectionState, size = dotSize)
            }
        }
    }
}
