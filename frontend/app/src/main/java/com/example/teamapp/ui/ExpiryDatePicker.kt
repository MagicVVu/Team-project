package com.example.teamapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.teamapp.R
import com.example.teamapp.ui.i18n.rememberUiStrings
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.coroutines.launch

@Composable
internal fun ExpiryDateField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    allowClear: Boolean = true,
    error: String? = null
) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    var shownValue by rememberSaveable { mutableStateOf(value) }
    var initialValue by rememberSaveable { mutableStateOf(value) }
    var wheelRevision by rememberSaveable { mutableIntStateOf(0) }

    // Changes made outside the wheel, such as photo OCR, reposition it.
    LaunchedEffect(value) {
        if (shownValue != value) {
            shownValue = value
            initialValue = value
            wheelRevision++
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(strings.get(R.string.ui_expiry_date), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            if (value.isBlank()) {
                Text(strings.get(R.string.ui_not_set), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            } else if (allowClear) {
                TextButton(
                    onClick = {
                        shownValue = ""
                        initialValue = ""
                        wheelRevision++
                        onValueChange("")
                    },
                    modifier = Modifier.testTag("expiry-wheel-clear"),
                    enabled = enabled
                ) { Text(strings.get(R.string.ui_clear)) }
            }
        }
        key(wheelRevision) {
            val initial = remember {
                runCatching { LocalDate.parse(initialValue.trim()) }.getOrNull()
                    ?.takeIf { it.year in 1..9999 } ?: LocalDate.now()
            }
            ExpiryDateWheels(initial, hasDate = value.isNotBlank(), enabled = enabled) { date ->
                val formatted = date.toString()
                if (formatted != value) {
                    shownValue = formatted
                    onValueChange(formatted)
                }
            }
        }
        MotionErrorText(error)
    }
}

@Composable
private fun ExpiryDateWheels(initial: LocalDate, hasDate: Boolean, enabled: Boolean, onDateSelected: (LocalDate) -> Unit) {
    val strings = rememberUiStrings()
    val colors = MaterialTheme.colorScheme
    val years = rememberLazyListState(initial.year - 1)
    val months = rememberLazyListState(initial.monthValue - 1)
    val days = rememberLazyListState(initial.dayOfMonth - 1)
    val yearMonth by remember { derivedStateOf { YearMonth.of(years.centeredIndex() + 1, months.centeredIndex() + 1) } }
    val daysInMonth = yearMonth.lengthOfMonth()
    val centeredDate by remember {
        derivedStateOf { yearMonth.atDay((days.centeredIndex() + 1).coerceAtMost(yearMonth.lengthOfMonth())) }
    }
    val scrolling by remember {
        derivedStateOf { years.isScrollInProgress || months.isScrollInProgress || days.isScrollInProgress }
    }
    val publishDate by rememberUpdatedState(onDateSelected)
    val canSelect by rememberUpdatedState(enabled)

    // Commit only after scrolling settles, and leave an untouched empty field unset.
    LaunchedEffect(years, months, days) {
        var previous = centeredDate
        snapshotFlow { if (scrolling) null else centeredDate }.collect { date ->
            if (date != null && date != previous) {
                previous = date
                if (canSelect) publishDate(date)
            }
        }
    }

    val rowHeight = maxOf(48.dp, with(LocalDensity.current) { 28.sp.toDp() } + 8.dp)
    val yearLabel = strings.get(R.string.ui_date_wheel_year)
    val monthLabel = strings.get(R.string.ui_date_wheel_month)
    val dayLabel = strings.get(R.string.ui_date_wheel_day)
    val highlighted = hasDate || scrolling
    val bandShape = RoundedCornerShape(10.dp)
    val selectCentered = { if (!scrolling) publishDate(centeredDate) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            DateWheelLabel(yearLabel, Modifier.weight(1.3f))
            DateWheelLabel(monthLabel, Modifier.weight(1f))
            DateWheelLabel(dayLabel, Modifier.weight(1f))
        }
        Box {
            Box(
                Modifier.align(Alignment.Center).fillMaxWidth().height(rowHeight)
                    .background(if (highlighted) colors.primaryContainer else colors.surfaceVariant, bandShape)
                    .border(1.dp, colors.primary.copy(alpha = if (highlighted) .9f else .65f), bandShape)
            )
            Row(Modifier.fillMaxWidth()) {
                DateWheel(years, 9999, yearLabel, "year", 4, rowHeight, highlighted, enabled, selectCentered, Modifier.weight(1.3f))
                DateWheel(months, 12, monthLabel, "month", 2, rowHeight, highlighted, enabled, selectCentered, Modifier.weight(1f))
                DateWheel(days, daysInMonth, dayLabel, "day", 2, rowHeight, highlighted, enabled, selectCentered, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DateWheelLabel(text: String, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun DateWheel(
    state: LazyListState,
    count: Int,
    label: String,
    name: String,
    digits: Int,
    rowHeight: Dp,
    highlighted: Boolean,
    enabled: Boolean,
    onCenteredClick: () -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val centeredIndex by remember(state, count) { derivedStateOf { state.centeredIndex().coerceAtMost(count - 1) } }
    LazyColumn(
        modifier = modifier.height(rowHeight * 3)
            .testTag("expiry-wheel-$name").selectableGroup(),
        state = state,
        userScrollEnabled = enabled,
        contentPadding = PaddingValues(vertical = rowHeight),
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center)
    ) {
        items(count) { index ->
            val centered = index == centeredIndex
            val selected = centered && highlighted
            val number = (index + 1).toString().padStart(digits, '0')
            Box(
                Modifier.fillMaxWidth().height(rowHeight).testTag("expiry-wheel-$name-${index + 1}")
                    .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = {
                        if (centered) onCenteredClick()
                        else scope.launch { state.animateScrollToItem(index) }
                    })
                    .semantics { contentDescription = "$label $number" },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    number,
                    color = when {
                        selected -> colors.onPrimaryContainer
                        centered -> colors.onSurface
                        else -> colors.onSurfaceVariant
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontSize = if (centered) 22.sp else 18.sp,
                    fontWeight = if (centered) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

private fun LazyListState.centeredIndex(): Int {
    val layout = layoutInfo
    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
    return layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
        ?: firstVisibleItemIndex
}
