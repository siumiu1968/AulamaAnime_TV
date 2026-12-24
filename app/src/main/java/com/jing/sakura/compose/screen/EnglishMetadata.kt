package com.jing.sakura.compose.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.data.EnglishEntry
import com.jing.sakura.repo.CycaniSource

internal val LocalEnglishCatalog = compositionLocalOf { EnglishCatalog.empty }

@Composable
internal fun AnimeData.englishEntry(): EnglishEntry? =
    if (sourceId == CycaniSource.SOURCE_ID) LocalEnglishCatalog.current.lookup(id, year) else null
