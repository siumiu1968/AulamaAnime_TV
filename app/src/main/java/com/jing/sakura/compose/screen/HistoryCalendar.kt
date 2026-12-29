package com.jing.sakura.compose.screen

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.theme.TvDialog
import com.jing.sakura.history.LibraryShelf
import com.jing.sakura.history.WatchCalendar

internal fun watchDate(key: Int) = "${key / 10000}年${key / 100 % 100}月${key % 100}日"

@Composable
internal fun FavoriteMonthPicker(
    shelves: List<LibraryShelf>, index: Int, close: () -> Unit, choose: (LibraryShelf) -> Unit
) {
    val years = remember(shelves) {
        shelves.filter { it.watchMonth != null }.groupBy { it.watchMonth!! / 100 }
    }
    val current = shelves.getOrNull(index)
    val unwatched = shelves.lastOrNull()?.takeIf { it.watchMonth == null }
    var year by remember(shelves) { mutableIntStateOf(current?.watchMonth?.div(100) ?: years.keys.first()) }
    val start = remember { FocusRequester() }
    val months = remember { FocusRequester() }
    val activeYear = remember { FocusRequester() }
    TvDialog(close) {
        ClearVideoDim()
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(.28f)).focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null, onClick = close))
            Column(Modifier.cardOpening().clip(RoundedCornerShape(27.dp)).background(Color(0xff171925)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Heading(words("跳至月份", en = "Go to month"), 21)
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.width(102.dp).heightIn(max = 232.dp).verticalScroll(rememberScrollState())
                        .focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        years.keys.forEach { option ->
                            val initial = if (option == current?.watchMonth?.div(100)) Modifier.focusRequester(start) else Modifier
                            val selected = if (option == year) initial.focusRequester(activeYear) else initial
                            Action("${option}年", selected.fillMaxWidth().focusProperties { right = months },
                                selected = option == year, onFocus = { year = option }) {
                                year = option
                                months.requestFocus()
                            }
                        }
                    }
                    Column(Modifier.width(247.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.fillMaxWidth().focusRequester(months).focusGroup(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            years.getValue(year).asReversed().chunked(3).forEach { group ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    group.forEachIndexed { column, shelf ->
                                        val cell = Modifier.width(77.dp).focusProperties { if (column == 0) left = activeYear }
                                        Action("${shelf.watchMonth!! % 100}月", cell,
                                            selected = shelf == current) { choose(shelf) }
                                    }
                                }
                            }
                        }
                        if (unwatched != null) {
                            val initial = if (unwatched == current) Modifier.focusRequester(start) else Modifier
                            Action(unwatched.title, initial.fillMaxWidth(), selected = unwatched == current) { choose(unwatched) }
                        }
                    }
                }
            }
            TakeFocus(start)
        }
    }
}

@Composable
internal fun HistoryCalendar(dates: WatchCalendar, selected: Int?, marked: Set<Int>,
                            close: () -> Unit, choose: (Int?) -> Unit) {
    val focus = remember { FocusRequester() }
    val initial = selected ?: dates.today
    var month by remember { mutableStateOf(dates.month(initial / 100)) }
    val previous = words("上個月", en = "Previous month")
    val next = words("下個月", en = "Next month")
    val watched = words("有觀看紀錄", "睇過", en = "Watched")
    TvDialog(close) {
        ClearVideoDim()
        Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(.28f)).focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null, onClick = close))
            Row(Modifier.cardOpening().clip(RoundedCornerShape(27.dp)).background(Color(0xff171925)).padding(26.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.width(350.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        for (direction in listOf(-1, 1)) {
                            if (direction > 0) Heading("${month.key / 100}年${month.key % 100}月", 22)
                            val enabled = direction < 0 || month.key < dates.today / 100
                            Frame(Modifier.size(38.dp).semantics {
                                contentDescription = if (direction < 0) previous else next
                                if (!enabled) disabled()
                            }, {}, { if (enabled) month = dates.month(month.key, direction) }) { focused ->
                                Icon(if (direction < 0) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight, null,
                                    Modifier.align(Alignment.Center), tint = if (enabled || focused) Color.White else Fog.copy(.32f))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row {
                        words("一二三四五六日", en = "MTWTFSS").forEach {
                            Box(Modifier.size(50.dp, 30.dp), contentAlignment = Alignment.Center) {
                                Caption(it.toString(), size = 14)
                            }
                        }
                    }
                    repeat(6) { week ->
                        Row {
                            repeat(7) { column ->
                                val number = 1 + week * 7 + column - month.offset
                                val key = month.key * 100 + number
                                Box(Modifier.size(50.dp, 41.dp), contentAlignment = Alignment.Center) {
                                    if (number in 1..month.days) {
                                        if (key > dates.today) Text("$number", color = Fog.copy(.33f), fontSize = 16.sp)
                                        else DateButton(key, key in marked, key == selected, localizedText(watchDate(key)) +
                                            if (key in marked) " $watched" else "",
                                            if (key == initial) Modifier.focusRequester(focus) else Modifier) { choose(key) }
                                    }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.width(138.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Heading(words("觀看日期", en = "Date watched"), 19, Modifier.height(43.dp))
                    Action(words("全部", en = "All"), Modifier.fillMaxWidth(), selected = selected == null) { choose(null) }
                    Action(words("今日","今日","今天", en = "Today"), Modifier.fillMaxWidth(), selected = selected == dates.today) { choose(dates.today) }
                    Action(words("昨日","尋日","昨天", en = "Yesterday"), Modifier.fillMaxWidth(), selected = selected == dates.yesterday) { choose(dates.yesterday) }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(Rose, CircleShape))
                        Caption(watched, Modifier.padding(start = 9.dp))
                    }
                }
            }
            TakeFocus(focus)
        }
    }
}

@Composable
private fun DateButton(day: Int, recorded: Boolean, selected: Boolean, label: String, modifier: Modifier, choose: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    Box(modifier.size(38.dp).onFocusChanged { focus = it.isFocused }.clip(CircleShape)
        .background(if (focus) Color.White else if (selected) Rose else Color.Transparent)
        .semantics { contentDescription = label; this.selected = selected }
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = choose),
        contentAlignment = Alignment.Center) {
        Text((day % 100).toString(), color = if (focus || selected) Ink else Color.White, fontSize = 16.sp)
        if (recorded) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(5.dp)
            .background(if (selected || focus) Ink else Rose, CircleShape))
    }
}
