package link.agroculturescare.document

import android.content.Context

/** Тот же Markdown из assets targetContext, который индексирует приложение. */
internal inline fun <T> withBundledKnowledge(context: Context, block: (String) -> T): T =
    block(BundledKnowledge(context).readMarkdown())
