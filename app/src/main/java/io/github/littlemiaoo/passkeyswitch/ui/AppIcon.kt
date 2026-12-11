package io.github.littlemiaoo.passkeyswitch.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap

/** 取不到图标时（已卸载或对本 App 不可见）显示圆形占位。 */
@Composable
fun AppIcon(packageName: String, modifier: Modifier = Modifier) {
    val packageManager = LocalContext.current.packageManager
    // 按最大显示尺寸取位图，小尺寸由 Image 缩放
    val sizePx = with(LocalDensity.current) { ICON_SIZE.roundToPx() }
    val bitmap = remember(packageName, sizePx) { loadIcon(packageManager, packageName, sizePx) }
    val sized = modifier.size(ICON_SIZE)
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, modifier = sized)
    } else {
        Box(
            sized
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
    }
}

@Composable
fun IconBlock(icon: Int, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(ICON_SIZE)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

private val ICON_SIZE = 40.dp

private fun loadIcon(packageManager: PackageManager, packageName: String, sizePx: Int): ImageBitmap? = try {
    packageManager.getApplicationIcon(packageName).toBitmap(sizePx, sizePx).asImageBitmap()
} catch (e: Exception) {
    // 未安装、不可见，或个别图标绘制出错
    null
}
