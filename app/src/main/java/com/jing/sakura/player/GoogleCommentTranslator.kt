package com.jing.sakura.player

import androidx.annotation.RequiresApi
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

/** Google supplies the model. Comment text is translated on the TV. */
@RequiresApi(23)
internal class GoogleCommentTranslator : CommentTranslator {
    private val translator = Translation.getClient(TranslatorOptions.Builder()
        .setSourceLanguage(TranslateLanguage.CHINESE)
        .setTargetLanguage(TranslateLanguage.ENGLISH)
        .build())

    override suspend fun prepare(downloading: suspend () -> Unit) {
        val model = TranslateRemoteModel.Builder(TranslateLanguage.CHINESE).build()
        if (!RemoteModelManager.getInstance().isModelDownloaded(model).await()) downloading()
        // The TV may be on Ethernet. The viewer opts in before this first request.
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
    }

    override suspend fun translate(text: String): String = translator.translate(text).await()
    override fun close() = translator.close()
}
