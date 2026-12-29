@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.jing.sakura.compose.theme.TvDialog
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
import com.jing.sakura.home.CategoryViewModel
import com.jing.sakura.repo.WebPageRepository

@Composable fun AnimeCategoryScreen(viewModel: CategoryViewModel) {
    val categoriesResource = viewModel.categories.collectAsState().value
    val title = words("發現", "探索", en = "Discover")
    if (categoriesResource !is Resource.Success) {
        if (categoriesResource is Resource.Error) ProgressScreen(true) { viewModel.loadCategories() }
        else CatalogWaiting(title)
        return
    }
    val categoryGroups = categoriesResource.data.filter { it.group.categories.isNotEmpty() }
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
    val hasResults = pagingItems.itemCount > 0
    LaunchedEffect(viewModel, hasResults) {
        if (hasResults) viewModel.refreshMissingFilters()
    }
    val filters = remember { DiscoverFilter() }
    var show by remember { mutableStateOf(false) }
    val summary = categoryGroups.mapNotNull { wrapper ->
        val group = wrapper.group
        group.categories.firstOrNull { it.value.isNotBlank() && it.value == appliedValues[group.key] }?.label
    }.joinToString("   ·   ")
    Box(Modifier.fillMaxSize().background(Ink)) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberDiscoverScroll()) {
            key(appliedFilterSnapshot) {
                CatalogGrid(pagingItems, header = filters) { DetailActivity.startActivity(context, it, viewModel.sourceId) }
            }
        }
        Row(Modifier.fillMaxWidth().height(DiscoverHeaderHeight).padding(horizontal = Margin), horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PageTitle(title)
            Caption(summary, Modifier.weight(1f))
            Action(words("篩選", en = "Filter"), Modifier.focusRequester(filters.button).onGloballyPositioned {
                filters.bounds = it.boundsInRoot()
            }.focusProperties {
                // The grid extends under this button, so point explicitly to the first row.
                if (pagingItems.itemCount > 0) down = filters.firstRow[minOf(filters.column, pagingItems.itemCount - 1)]
            }, Icons.Rounded.Tune, idleColor = Color.White.copy(alpha = 0f)) { show = true }
        }
    }
    TakeFocus(filters.button)
    if (show) {
        LaunchedEffect(viewModel) { viewModel.refreshMissingFilters() }
        val apply = remember { FocusRequester() }
        TvDialog({ show = false }) {
            ClearVideoDim()
            Column(Modifier.fillMaxSize().cardOpening().background(Ink.copy(.97f)).padding(vertical = 28.dp)) {
                Row(Modifier.padding(horizontal = Margin),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Heading(words("篩選", en = "Filter"),modifier = Modifier.weight(1f))
                    Action(words("套用","確定", en = "Apply"),Modifier.focusRequester(apply),Icons.Rounded.Check) {
                        viewModel.applyUserSelectedCategories()
                        show = false
                    }
                    Action(words("關閉", en = "Close")) { show = false }
                }
                LazyColumn(Modifier.padding(top = 10.dp).fillMaxSize()) {
                    items(categoryGroups) { wrapper ->
                        val group = wrapper.group
                        Heading(group.name,16,Modifier.padding(start = Margin,top = 10.dp))
                        val start = group.categories.indexOfFirst { it.value == selectedValues[group.key] }.coerceAtLeast(0)
                        FilterOptions(start) {
                            items(group.categories) { option ->
                                val checked = option.value == selectedValues[group.key]
                                Action(option.label, icon = if (checked) Icons.Rounded.Check else null, selected = checked, compact = true) {
                                    viewModel.onUserSelect(group.key, option.value)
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

@Composable
private fun FilterOptions(start: Int, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState(start)
    val inset = with(LocalDensity.current) { Margin.toPx() }
    val reduced = motion() == 0
    // Let the focus pill move on its own until a label approaches a screen edge.
    val spec = remember(inset, reduced) {
        object : BringIntoViewSpec {
            override val scrollAnimationSpec: AnimationSpec<Float> =
                if (reduced) snap() else spring(dampingRatio = 1f, stiffness = 690f)
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = when {
                offset < inset -> offset - inset
                offset + size > containerSize - inset -> offset + size - containerSize + inset
                else -> 0f
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        SlidingActions(large = true) { indicator ->
            val edges = Modifier.drawWithCache {
                val left = Brush.horizontalGradient(listOf(Ink, Color.Transparent), endX = inset)
                val right = Brush.horizontalGradient(listOf(Color.Transparent, Ink), startX = size.width - inset)
                onDrawWithContent {
                    drawContent()
                    if (state.canScrollBackward) drawRect(left)
                    if (state.canScrollForward) drawRect(right)
                }
            }
            LazyRow(Modifier.fillMaxWidth().focusGroup().then(edges).then(indicator), state = state,
                contentPadding = PaddingValues(horizontal = Margin, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp), content = content)
        }
    }
}
