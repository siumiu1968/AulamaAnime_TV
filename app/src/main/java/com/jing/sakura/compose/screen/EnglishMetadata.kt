package com.jing.sakura.compose.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.data.EnglishEntry
import com.jing.sakura.repo.CycaniSource

internal val LocalEnglishCatalog = compositionLocalOf { EnglishCatalog.empty }

@Composable
internal fun AnimeData.englishEntry(): EnglishEntry? =
    if (LocalTvLanguage.current == TvLanguage.English)
        LocalEnglishCatalog.current.display(if (sourceId == CycaniSource.SOURCE_ID) id else "", year, title, description)
    else null
