package tv.withaibuild.customiuizer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import tv.withaibuild.customiuizer.R

@Composable
fun SettingsSection(title: String, first: Boolean = false) {
    val v = LocalVintage.current
    if (v != null) {
        Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = if (first) 4.dp else 15.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.semantics { heading() },
                style = v.type.labelLarge, color = v.ink)
            VintageRule(v, Modifier.weight(1f))
        }
        return
    }
    Text(title, Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, bottom = 6.dp)
        .semantics { heading() }, style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun SettingsActionRow(title: String, summary: String = "", value: String = "", enabled: Boolean = true,
    tag: String = title, shape: Shape? = null,
    onClick: (() -> Unit)? = null,
) {
    val vintage = LocalVintage.current
    val modifier = Modifier.fillMaxWidth().testTag(tag)
    val content: @Composable () -> Unit = {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp,
            vertical = dimensionResource(R.dimen.preference_item_padding_top)).alpha(if (enabled) 1f else .45f),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = if (vintage == null) Arrangement.Top else Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = vintage?.ink ?: Color.Unspecified)
                if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (summary.isNotEmpty() && value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (summary.isEmpty() && value.isNotEmpty()) Text(value, Modifier.weight(.55f),
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = vintage?.colors?.primary ?: MaterialTheme.colorScheme.onSurfaceVariant)
            if (onClick != null) SettingsChevron()
        }
    }
    if (vintage != null) {
        val row = modifier.background(vintage.colors.surface).bevel(vintage)
        Box(if (onClick == null) row else row.clickable(enabled, role = Role.Button, onClick = onClick)) { content() }
    } else {
        val surfaceShape = shape ?: RoundedCornerShape(dimensionResource(R.dimen.preference_group_radius))
        if (onClick == null) Surface(modifier, shape = surfaceShape, content = content)
        else Surface(onClick = onClick, modifier = modifier, enabled = enabled, shape = surfaceShape, content = content)
    }
}

@Composable
internal fun SettingsChevron() {
    val v = LocalVintage.current
    if (v != null) {
        Spacer(Modifier.size(16.dp).drawWithCache {
            val dx = if (layoutDirection == LayoutDirection.Rtl) -3.5.dp.toPx() else 3.5.dp.toPx()
            val mid = size.width / 2
            val triangle = Path().apply {
                moveTo(mid - dx, 2.dp.toPx())
                lineTo(mid + dx, mid)
                lineTo(mid - dx, size.height - 2.dp.toPx())
                close()
            }
            onDrawBehind { drawPath(triangle, v.ink) }
        })
        return
    }
    Icon(painterResource(R.drawable.ic_settings_chevron), null, Modifier.size(24.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun VintageRule(v: Vintage, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(2.dp)) {
        val cut = 1.dp.roundToPx().toFloat()
        drawRect(v.shade, size = Size(size.width, cut))
        drawRect(v.light, Offset(0f, cut), Size(size.width, size.height - cut))
    }
}
