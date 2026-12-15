package com.jing.sakura.search

import android.content.Context
import android.app.ActivityOptions
import androidx.compose.ui.geometry.Rect
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import com.jing.sakura.R
import com.jing.sakura.compose.screen.SearchScreen
import com.jing.sakura.compose.theme.setAulamaTvContent
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

class SearchActivity : com.jing.sakura.CinemaActivity() {

    @OptIn(ExperimentalTvMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sourceId = intent.getStringExtra("source")!!
        val viewModel by viewModel<SearchViewModel> { parametersOf(sourceId) }
        setAulamaTvContent {
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .fillMaxSize()
            ) {
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface
                ) {
                    SearchScreen(viewModel)
                }
            }
        }
    }

    companion object {
        fun startActivity(context: Context, sourceId: String, origin: Rect? = null) {
            Intent(context, SearchActivity::class.java).let {
                it.putExtra("source", sourceId)
                if (origin != null && !origin.isEmpty && context is ComponentActivity) {
                    val root = context.window.decorView
                    val x = origin.left.toInt()
                    val y = origin.top.toInt()
                    val w = origin.width.toInt()
                    val h = origin.height.toInt()
                    val reveal = if (android.os.Build.VERSION.SDK_INT >= 23)
                        ActivityOptions.makeClipRevealAnimation(root, x, y, w, h)
                    else ActivityOptions.makeScaleUpAnimation(root, x, y, w, h)
                    context.startActivity(it, reveal.toBundle())
                } else context.startActivity(it)
            }
        }
    }
}
