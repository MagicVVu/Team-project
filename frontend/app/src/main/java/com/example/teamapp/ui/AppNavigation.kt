package com.example.teamapp.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.teamapp.R
import com.example.teamapp.ui.i18n.rememberUiStrings
import com.example.teamapp.ui.theme.LocalLightDesign

private data class NavTab(val label: String, val outline: String, @param:DrawableRes val filled: Int)

private val navTabs = listOf(
    NavTab("首页", "home", R.drawable.ic_nav_home_filled),
    NavTab("库存", "shelf", R.drawable.ic_nav_stock_filled),
    NavTab("清单", "cart", R.drawable.ic_nav_shop_filled),
    NavTab("我的", "person", R.drawable.ic_nav_profile_filled),
)

@Composable
internal fun AppNavigation(selected: Int, select: (Int) -> Unit) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val barColor = if (LocalLightDesign.current) Color(0xFFF4F3E3) else DarkHeaderColor
    val foreground = colors.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelMedium

    Row(
        Modifier.fillMaxWidth().background(barColor).border(1.dp, colors.outlineVariant)
            .navigationBarsPadding().padding(horizontal = 12.dp, vertical = 9.dp)
            .height(IntrinsicSize.Min).selectableGroup()
    ) {
        navTabs.forEachIndexed { index, tab ->
            val active = selected == index
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                if (pressed) .92f else 1f,
                tween(AppMotion.Quick, easing = AppMotion.easing), label = "nav-icon-press"
            )
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .selectable(active, interactionSource = interaction, indication = null,
                        role = Role.Tab, onClick = { select(index) })
                    .padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    Modifier.size(30.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                    contentAlignment = Alignment.Center
                ) {
                    if (active) {
                        Icon(painterResource(tab.filled), contentDescription = null,
                            modifier = Modifier.size(27.dp), tint = foreground)
                    } else {
                        DesignGlyph(tab.outline, Modifier.size(27.dp), foreground)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(strings.label(tab.label), modifier = Modifier.weight(1f, fill = false),
                        style = labelStyle, fontWeight = if (active) FontWeight.Bold else labelStyle.fontWeight,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = foreground)
                    if (active) {
                        Icon(painterResource(R.drawable.ic_nav_paw), contentDescription = null,
                            modifier = Modifier.size(10.dp), tint = foreground)
                    }
                }
            }
        }
    }
}
