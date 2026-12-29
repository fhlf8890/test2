package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppIconCache

@Composable
fun AppIconBadge(
    packageName: String?,
    contentDescription: String?,
    size: Dp = 40.dp,
    cornerRadius: Dp = 10.dp,
    fallbackIconRes: Int = R.drawable.ic_gamepad,
    fallbackContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    fallbackTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var bitmap by remember(packageName) {
        mutableStateOf<ImageBitmap?>(packageName?.let { AppIconCache.getCached(it) })
    }

    LaunchedEffect(packageName) {
        if (packageName.isNullOrBlank()) {
            bitmap = null
        } else if (bitmap == null) {
            bitmap = AppIconCache.load(context, packageName)
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(if (bitmap != null) Color.Transparent else fallbackContainerColor),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painter = painterResource(fallbackIconRes),
                contentDescription = contentDescription,
                tint = fallbackTint,
                modifier = Modifier.size(size * 0.54f),
            )
        }
    }
}
