package com.jing.sakura.search

import com.jing.sakura.compose.common.TvLanguage

internal const val SEARCH_HISTORY_LIMIT = 5

internal fun searchResultTitle(keyword: String, language: TvLanguage = TvLanguage.Traditional): String =
    if (language == TvLanguage.English) "Results for \"${keyword.trim()}\""
    else "「${keyword.trim()}」搜尋結果"

internal fun normalizeSearchKeyword(keyword: String): String = keyword
    .trim()
    .replace(Regex("\\s+"), " ")
    .take(120)

internal fun searchKeywordKey(keyword: String): String =
    normalizeSearchKeyword(keyword).lowercase()

internal fun latestSearchKeywords(keywords: Iterable<String>): List<String> = keywords
    .map(::normalizeSearchKeyword)
    .filter(String::isNotBlank)
    .distinctBy(::searchKeywordKey)
    .take(SEARCH_HISTORY_LIMIT)
