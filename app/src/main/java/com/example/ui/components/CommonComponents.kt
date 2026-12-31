package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ProfileSupportStatus
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorBgDark
import com.example.ui.theme.StatusErrorBgLight
import com.example.ui.theme.StatusOk
import com.example.ui.theme.StatusOkBgDark
import com.example.ui.theme.StatusOkBgLight
import com.example.ui.theme.StatusWarn
import com.example.ui.theme.StatusWarnBgDark
import com.example.ui.theme.StatusWarnBgLight

@Composable
fun StatusPill(
    label: String,
    accent: Color,
    background: Color,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = background,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                maxLines = 1
            )
        }
    }
}

@Composable
fun SupportStatusBadge(
    status: ProfileSupportStatus,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val (label, fg, bg) = when (status) {
        ProfileSupportStatus.TESTED -> Triple(
            stringResource(R.string.status_tested),
            StatusOk,
            if (isDark) StatusOkBgDark else StatusOkBgLight
        )
        ProfileSupportStatus.EXPERIMENTAL -> Triple(
            stringResource(R.string.status_experimental),
            StatusWarn,
            if (isDark) StatusWarnBgDark else StatusWarnBgLight
        )
        ProfileSupportStatus.NOT_WORKING -> Triple(
            stringResource(R.string.status_not_working),
            StatusError,
            if (isDark) StatusErrorBgDark else StatusErrorBgLight
        )
    }
    StatusPill(label = label, accent = fg, background = bg, modifier = modifier)
}

@Composable
fun MetricChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
