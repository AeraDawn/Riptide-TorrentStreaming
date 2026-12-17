package io.github.aeradawn.riptide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// The app's buttons: round icon, back, gradient (primary) and ghost (secondary).

/**
 * The player's round buttons each sit in a slot this wide, so a row beside the seek bar
 * (back, play, forward) lines up with the row under it (subtitles, aspect, more): the play
 * button is a little bigger than the others.
 */
@Composable
fun ButtonSlot(content: @Composable () -> Unit) = Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { content() }

/** Space between slotted player buttons (same in both rows). */
val ButtonSlotGap = 10.dp

/** "Skip intro" over the video while the opening plays (P12). */
@Composable
fun SkipIntroButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.6f))
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(50))
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.SkipNext, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Skip intro", color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun CircleIconButton(icon: ImageVector, contentDescription: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (ThemeState.opaqueButtons) Palette.Sheet else Palette.Night.copy(alpha = 0.8f))
            .border(1.dp, Palette.Text.copy(alpha = 0.1f), CircleShape)
            .bouncyClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = Palette.Text, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun BackButton(modifier: Modifier = Modifier, onClick: () -> Unit) =
    CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", modifier, onClick)

/** Primary call-to-action with the brand gradient. */
@Composable
fun GradientButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(r(16)))
            .background(if (enabled) BrandGradientH else Brush.linearGradient(listOf(Palette.Haze, Palette.Haze)))
            .aeroGloss()
            .bouncyClickable(enabled = enabled && !loading, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (loading) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                Spacer(Modifier.width(10.dp))
            } else if (icon != null) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Secondary action: glassy pill. */
@Composable
fun GhostButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .height(52.dp)
            .clip(RoundedCornerShape(r(16)))
            .background(Palette.glass(0.07f))
            .border(1.dp, Palette.Text.copy(alpha = 0.1f), RoundedCornerShape(r(16)))
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = Palette.Text, modifier = Modifier.size(20.dp))
            if (text.isNotEmpty()) Spacer(Modifier.width(8.dp))
        }
        if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.labelLarge, color = Palette.Text)
    }
}
