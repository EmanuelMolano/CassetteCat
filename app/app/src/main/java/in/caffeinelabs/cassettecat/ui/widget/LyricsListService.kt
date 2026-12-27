package `in`.caffeinelabs.cassettecat.ui.widget

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import `in`.caffeinelabs.cassettecat.R

/** Rows of the lyrics widget when the lyrics have no timing. */
class LyricsListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = LyricsRows(applicationContext)
}

private class LyricsRows(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var lines: List<Pair<String, String?>> = emptyList()

    override fun onCreate() = load()
    override fun onDataSetChanged() = load()
    override fun onDestroy() = Unit

    private fun load() {
        lines = (LyricsWidgetProvider.current?.body as? LyricsBody.Full)?.lines.orEmpty()
    }

    override fun getCount(): Int = lines.size

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_lyrics_row)
        val (text, translation) = lines.getOrNull(position) ?: ("" to null)
        views.setTextViewText(R.id.widget_row_text, text)
        views.setTextViewText(R.id.widget_row_translation, translation.orEmpty())
        views.setViewVisibility(R.id.widget_row_translation, if (translation != null) View.VISIBLE else View.GONE)
        views.setTextColor(R.id.widget_row_translation, LyricsWidgetProvider.translationColor(context))
        views.setOnClickFillInIntent(R.id.widget_row, Intent())
        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}
