package io.github.littlemiaoo.passkeyswitch.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.littlemiaoo.passkeyswitch.ui.theme.LocalAppColors

/** 取不到图标时（已卸载或对本 App 不可见）显示占位块。 */
@Composable
fun AppIcon(packageName: String, modifier: Modifier = Modifier, size: Dp = ICON_SIZE) {
    val packageManager = LocalContext.current.packageManager
    val sizePx = with(LocalDensity.current) { size.roundToPx() }
    val bitmap = remember(packageName, sizePx) { loadIcon(packageManager, packageName, sizePx) }
    val sized = modifier
        .size(size)
        .clip(RoundedCornerShape(size * 0.27f))
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, modifier = sized)
    } else {
        Box(
            sized.background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
    }
}

@Composable
fun IconBlock(
    icon: Int,
    modifier: Modifier = Modifier,
    size: Dp = ICON_SIZE,
    containerColor: Color = LocalAppColors.current.iconContainer,
    contentColor: Color = LocalAppColors.current.onIconContainer,
    iconSize: Dp = 22.dp,
) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(13.dp))
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize),
        )
    }
}

private val ICON_SIZE = 44.dp

private fun loadIcon(packageManager: PackageManager, packageName: String, sizePx: Int): ImageBitmap? = try {
    packageManager.getApplicationIcon(packageName).toBitmap(sizePx, sizePx).asImageBitmap()
} catch (e: Exception) {
    // 未安装、不可见，或个别图标绘制出错
    null
}
