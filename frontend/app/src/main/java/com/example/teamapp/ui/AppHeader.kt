package com.example.teamapp.ui

import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.R
import androidx.compose.foundation.background
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.InventoryStore
import com.example.teamapp.data.status
import com.example.teamapp.ui.theme.LocalLightDesign
import com.example.teamapp.ui.theme.PageGutter

/** Shared header: the home wordmark starts at the margin; other pages keep their glyphs. */
@Composable
internal fun AppHeader(tab: Int, store: InventoryStore, reminders: () -> Unit, modifier: Modifier = Modifier, cloudReminderCount: Int? = null) {
    val strings = rememberUiStrings()
    val light = LocalLightDesign.current
    val ink = if (light) DesignInk else DarkInk
    val background = if (light) DesignHeaderColor else DarkHeaderColor
    val count = cloudReminderCount ?: store.items.count {
        val status = it.status(store.reminderDays)
        (status.low && store.notifications[0]) || (status.soon && store.notifications[1]) || (status.expired && store.notifications[2])
    }
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp)
        .background(background)
        .padding(horizontal = PageGutter, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppMotionContent(tab, Modifier.weight(1f), label = "header-title") { page ->
            if (page == 0) MewstowWordmark(
                Modifier.width(176.dp).height(40.dp).testTag("app-top-bar-title"), outlined = true
            ) else Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val glyph = listOf("", "shelf", "cart", "person")[page]
                DesignGlyph(glyph, Modifier.size(26.dp).testTag("app-top-bar-icon"), ink)
                Text(listOf("", strings.get(R.string.ui_inventory), strings.get(R.string.ui_shopping_list), strings.get(R.string.ui_profile))[page],
                    style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = ink, modifier = Modifier.testTag("app-top-bar-title").semantics { heading() })
            }
        }
        IconButton(onClick = reminders, modifier = Modifier.size(48.dp)
            .testTag("app-top-bar-notifications").semantics { contentDescription = strings.get(R.string.ui_stock_alerts) }) {
            BadgedBox(badge = {
                androidx.compose.animation.AnimatedVisibility(count > 0, enter = fadeIn(tween(AppMotion.Quick)) + scaleIn(tween(AppMotion.Duration)),
                    exit = fadeOut(tween(AppMotion.Quick)) + scaleOut(tween(AppMotion.Quick))) {
                    Badge(containerColor = if (light) MaterialTheme.colorScheme.error else Color(0xFF6C4740)) {
                        AppMotionContent(count, label = "reminder-count") { value -> Text(value.toString()) }
                    }
                }
            }) {
                DesignGlyph("bell", Modifier.size(22.dp), ink)
            }
        }
    }
}

@Composable
internal fun SubpageHeader(
    title: String,
    onBack: (() -> Unit)?,
    trailing: @Composable (Color) -> Unit = {},
) {
    val strings = rememberUiStrings()
    val light = LocalLightDesign.current
    val ink = if (light) DesignInk else DarkInk
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .background(if (light) DesignHeaderColor else DarkHeaderColor)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, strings.tr("返回", "Back"), tint = ink)
            }
        }
        Text(title, Modifier.weight(1f).padding(start = if (onBack == null) 12.dp else 0.dp)
            .testTag("subpage-title").semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        trailing(ink)
    }
}
