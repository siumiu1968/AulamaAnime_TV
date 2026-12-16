@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.common.rememberPosterImageRequest
import com.jing.sakura.compose.common.rememberReducedMotion
import com.jing.sakura.data.*
import com.jing.sakura.detail.DetailActivity
import kotlinx.coroutines.delay

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.paging.compose.collectAsLazyPagingItems
import android.speech.RecognizerIntent
import android.content.Intent
import com.jing.sakura.http.*
import com.jing.sakura.search.*

@Composable fun SearchScreen(viewModel: SearchViewModel) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val input = remember { FocusRequester() }
    val search = remember { FocusRequester() }
    val history = viewModel.searchHistoryPager.collectAsLazyPagingItems()
    var query by remember { mutableStateOf("") }
    var voiceMissing by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf<String?>(null) }
    val server by WebServerContext.serverUrl.collectAsState()
    val live = interactive()
    fun submit(text: String) {
        val keyword = normalizeSearchKeyword(text).take(120)
        if (keyword.isEmpty()) { input.requestFocus(); return }
        keyboard?.hide()
        query = keyword
        viewModel.saveHistory(keyword)
        SearchResultActivity.startActivity(context,keyword,viewModel.sourceId)
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::submit)
    }
    LaunchedEffect(live) { if (live) viewModel.refreshHistory() }
    DisposableEffect(live) {
        val handler = WsMessageHandler { operation,content ->
            // WebServerContext dispatches on Main and acknowledges after this returns.
            when (operation) {
                WebsocketOperation.INPUT -> query = content.take(120)
                WebsocketOperation.SUBMIT -> {
                    val text = content.ifEmpty { query }.take(120)
                    if (normalizeSearchKeyword(text).isEmpty()) {
                        return@WsMessageHandler WebsocketResult.Error("empty")
                    }
                    submit(text)
                }
                WebsocketOperation.PING -> Unit
            }
            WebsocketResult.Success
        }
        if (live) WebServerContext.registerMessageHandler(handler)
        onDispose { if (live) WebServerContext.unregisterMessageHandler(handler) }
    }
    Row(Modifier.fillMaxSize().background(Ink).padding(horizontal = Margin, vertical = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(56.dp)) {
        Column(Modifier.weight(1f)) {
            PageTitle(words("搜尋","搵動漫"),32)
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(query, { query = it.take(120) }, Modifier.fillMaxWidth().focusRequester(input)
                .focusProperties { down = search }, singleLine = true, shape = RoundedCornerShape(50),
                placeholder = { Caption(words("輸入作品名稱","輸入片名"), size = 17) },
                textStyle = MaterialTheme.typography.titleLarge.copy(color = Color.White, fontSize = 18.sp),
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Color.White) },
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color.White, cursorColor = Rose, unfocusedBorderColor = Fog.copy(.45f)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(query) }))
            Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(words("搜尋"), Modifier.focusRequester(search), Icons.Rounded.Search) { submit(query) }
                Action(words("語音搜尋"), icon = Icons.Rounded.Mic) {
                    runCatching { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)) }
                        .onFailure { voiceMissing = true }
                }
                if (query.isNotEmpty()) Action(words("清除"),icon = Icons.Rounded.Close) { query = ""; input.requestFocus() }
            }
            if (voiceMissing) Caption(words("這部電視未提供語音搜尋。","呢部電視未支援語音搜尋。"))
            if (history.itemCount > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading(words("最近搜尋"),19, Modifier.weight(1f))
                    Action(words("全部清除"), compact = true, destructive = true) { clear = "" }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(history.itemCount) { i ->
                        history[i]?.keyword?.let { text ->
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Action(text, Modifier.weight(1f), Icons.Rounded.History, compact = true,
                                    idleColor = Color.White.copy(.07f)) { submit(text) }
                                Action(words("刪除"), compact = true, destructive = true) { clear = text }
                            }
                        }
                    }
                }
            }
        }
        if (server.isNotBlank()) Column(Modifier.width(211.dp).padding(top = 67.dp),horizontalAlignment = Alignment.CenterHorizontally) {
            CodeImage(server, 204)
            Spacer(Modifier.height(22.dp))
            Heading(words("用手機輸入"),19)
            Spacer(Modifier.height(9.dp))
            Caption(words("連上相同 Wi-Fi 後掃碼","連同一個 Wi-Fi 再掃碼"))
        }
    }
    TakeFocus(input)
    clear?.let { keyword ->
        ConfirmChoice(if (keyword.isEmpty()) words("清除搜尋記錄？") else words("刪除這次搜尋？","刪除呢次搜尋？"),
            { clear = null }) {
            if (keyword.isEmpty()) viewModel.deleteAllHistory() else viewModel.deleteHistory(keyword)
            clear = null
            search.requestFocus()
        }
    }
}

@Composable internal fun ConfirmChoice(title: String,close: ()->Unit,ok: ()->Unit) {
    val focus = remember { FocusRequester() }
    Panel(title,close) {
        Action(words("取消"),Modifier.fillMaxWidth().focusRequester(focus), onClick = close)
        Action(words("確認"),Modifier.fillMaxWidth(),onClick = ok)
        TakeFocus(focus)
    }
}
