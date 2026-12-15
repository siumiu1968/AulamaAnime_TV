@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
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
import kotlinx.coroutines.launch

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.compose.collectAsLazyPagingItems
import org.koin.core.context.GlobalContext
import com.jing.sakura.home.CategoryGroupWrapper
import com.jing.sakura.home.CategoryViewModel
import com.jing.sakura.repo.WebPageRepository

@Composable fun AnimeCategoryScreen(viewModel: CategoryViewModel) {
    val categoriesResource = viewModel.categories.collectAsState().value
    if (categoriesResource !is Resource.Success) { ProgressScreen(categoriesResource is Resource.Error) { viewModel.loadCategories() }; return }
    val categoryGroups =
        (categoriesResource as Resource.Success<List<CategoryGroupWrapper>>).data
            .filter { it.group.categories.isNotEmpty() }
    val selectedValues by viewModel.userSelectedCategories.collectAsState()
    val appliedValues by viewModel.selectedCategories.collectAsState()
    val context = LocalContext.current
    val repository = remember {
        GlobalContext.get().get<WebPageRepository>()
    }
    val pageSize = remember(repository, viewModel.sourceId) {
        repository.requireAnimationSource(viewModel.sourceId).pageSize.coerceAtLeast(10)
    }
    val appliedFilterSnapshot = remember(appliedValues, categoryGroups) {
        orderedDiscoverFilters(
            categoryKeys = categoryGroups.map { it.group.key },
            selectedValues = appliedValues
        )
    }
    val pagerFlow = remember(
        repository,
        viewModel.sourceId,
        appliedFilterSnapshot,
        pageSize
    ) {
        Pager(
            config = PagingConfig(
                pageSize = pageSize,
                initialLoadSize = pageSize.coerceAtMost(15),
                prefetchDistance = 4,
                enablePlaceholders = false
            )
        ) {
            DiscoverCatalogPagingSource(
                selectedFilters = appliedFilterSnapshot,
                loader = DiscoverPageLoader { filters, page ->
                    repository.queryByCategory(
                        categories = filters,
                        page = page,
                        sourceId = viewModel.sourceId
                    )
                }
            )
        }.flow
    }
    val pagingItems = pagerFlow.collectAsLazyPagingItems()
    val filters = remember { FocusRequester() }
    var show by remember { mutableStateOf(false) }
    val summary = categoryGroups.mapNotNull { wrapper ->
        val group = wrapper.group
        group.categories.firstOrNull { it.value.isNotBlank() && it.value == appliedValues[group.key] }?.label
    }.joinToString("   ·   ")
    Column(Modifier.fillMaxSize().background(Ink)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Margin,vertical = 22.dp),horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PageTitle(words("發現","探索"))
            Caption(summary, Modifier.weight(1f))
            Action(words("篩選"),Modifier.focusRequester(filters),Icons.Rounded.Tune) { show = true }
        }
        key(appliedFilterSnapshot) { CatalogGrid(pagingItems,header = filters) { DetailActivity.startActivity(context,it,viewModel.sourceId) } }
    }
    TakeFocus(filters)
    if (show) {
        val apply = remember { FocusRequester() }
        Dialog(onDismissRequest = { show = false },properties = DialogProperties(usePlatformDefaultWidth=false)) {
            ClearVideoDim()
            Column(Modifier.fillMaxSize().cardOpening().background(Ink.copy(.97f)).padding(vertical = 28.dp)) {
                Row(Modifier.padding(horizontal = Margin),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Heading(words("篩選"),modifier = Modifier.weight(1f))
                    Action(words("套用","確定"),Modifier.focusRequester(apply),Icons.Rounded.Check) {
                        viewModel.applyUserSelectedCategories()
                        show = false
                    }
                    Action(words("關閉")) { show = false }
                }
                LazyColumn(Modifier.padding(top = 10.dp).fillMaxSize()) {
                    items(categoryGroups) { wrapper ->
                        val group = wrapper.group
                        Heading(group.name,16,Modifier.padding(start = Margin,top = 10.dp))
                        val start = group.categories.indexOfFirst { it.value == selectedValues[group.key] }.coerceAtLeast(0)
                        LazyRow(Modifier.fillMaxWidth().focusGroup(), state = rememberLazyListState(start),
                            contentPadding = PaddingValues(horizontal = Margin,vertical = 8.dp),horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            items(group.categories) { option ->
                                val checked = option.value == selectedValues[group.key]
                                Action(option.label,icon = if (checked) Icons.Rounded.Check else null,selected = checked,compact = true) {
                                    viewModel.onUserSelect(group.key,option.value)
                                }
                            }
                        }
                    }
                }
            }
            TakeFocus(apply)
        }
    }
}
