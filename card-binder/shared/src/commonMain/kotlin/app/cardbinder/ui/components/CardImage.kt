package app.cardbinder.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cardbinder.platform.CARD_ASPECT
import app.cardbinder.platform.rememberCardImage
import app.cardbinder.ui.theme.BinderColors

/** カード比率の画像。画像が無ければ名前入りのプレースホルダー。 */
@Composable
fun CardImage(
    path: String?,
    placeholderText: String,
    modifier: Modifier = Modifier,
    maxSizePx: Int = 480,
) {
    val shape = RoundedCornerShape(6.dp)
    val bitmap = rememberCardImage(path, maxSizePx)
    Box(
        modifier = modifier
            .aspectRatio(CARD_ASPECT)
            .clip(shape)
            .background(BinderColors.Pocket)
            .border(1.dp, BinderColors.PocketBorder, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = placeholderText,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // ポケット（スリーブ）の光沢
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.10f),
                        0.35f to Color.Transparent,
                        1f to Color.Transparent,
                    ),
                ),
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) {
                Icon(Icons.Outlined.Style, contentDescription = null, tint = BinderColors.PocketBorder)
                Text(
                    placeholderText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
