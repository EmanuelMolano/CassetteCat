package `in`.caffeinelabs.cassettecat.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import `in`.caffeinelabs.cassettecat.MainActivity
import `in`.caffeinelabs.cassettecat.R

/** What the lyrics widget shows under the song. */
internal sealed interface LyricsBody {
    data class Message(val text: Int) : LyricsBody

    // The line being sung, its translation and the line that comes next.
    data class Line(val current: String, val translation: String?, val next: String?, val note: Int?) : LyricsBody

    // Lyrics without timing, read by scrolling.
    data class Full(val lines: List<Pair<String, String?>>, val note: Int?) : LyricsBody
}

internal data class LyricsWidgetState(
    val title: String?,
    val artist: String?,
    val isPlaying: Boolean,
    val art: Bitmap?,
    val body: LyricsBody
)

class LyricsWidgetProvider : AppWidgetProvider() {

    // Android asks for a redraw on add, reboot or launcher restart.
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val state = current ?: idle()
        appWidgetIds.forEach { draw(context, appWidgetManager, it, state, scrollToTop = false) }
        onWidgetsAdded?.invoke()
    }

    internal companion object {
        @Volatile var current: LyricsWidgetState? = null
            private set

        @Volatile var onWidgetsAdded: (() -> Unit)? = null
        @Volatile var onLyricsChosen: (() -> Unit)? = null

        private val TRANSLATION_COLOR = 0xFFF29C92.toInt()

        private fun idle() = LyricsWidgetState(
            title = null,
            artist = null,
            isPlaying = false,
            art = null,
            body = LyricsBody.Message(R.string.lyrics_widget_idle)
        )

        fun widgetIds(context: Context): IntArray = runCatching {
            AppWidgetManager.getInstance(context)
                ?.getAppWidgetIds(ComponentName(context, LyricsWidgetProvider::class.java))
        }.getOrNull() ?: IntArray(0)

        // Follows the app's accent, lightened so it stays readable on the dark card.
        fun translationColor(context: Context): Int =
            CassetteWidgetProvider.savedAccent(context)
                ?.let { ColorUtils.blendARGB(it, Color.WHITE, 0.45f) }
                ?: TRANSLATION_COLOR

        @Synchronized
        fun show(context: Context, state: LyricsWidgetState) {
            val previous = current
            if (state == previous) return
            current = state
            runCatching {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = widgetIds(context)
                if (ids.isEmpty()) return
                val body = state.body
                // From one line to the next only text changes, so the cover isn't sent again.
                if (body is LyricsBody.Line && previous?.body is LyricsBody.Line && previous.copy(body = body) == state) {
                    val views = RemoteViews(context.packageName, R.layout.widget_lyrics)
                    bindLine(context, views, body)
                    bindNote(context, views, body.note)
                    manager.partiallyUpdateAppWidget(ids, views)
                    return
                }
                val newLines = body is LyricsBody.Full && previous?.body != body
                ids.forEach { draw(context, manager, it, state, scrollToTop = newLines) }
                if (newLines) {
                    @Suppress("DEPRECATION")
                    manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_lyrics_list)
                }
            }
        }

        // For a change of accent colour, which the state doesn't hold.
        @Synchronized
        fun redraw(context: Context) {
            runCatching {
                val state = current ?: return
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = widgetIds(context)
                ids.forEach { draw(context, manager, it, state, scrollToTop = false) }
                @Suppress("DEPRECATION")
                manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_lyrics_list)
            }
        }

        private fun draw(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            state: LyricsWidgetState,
            scrollToTop: Boolean
        ) {
            runCatching {
                val views = RemoteViews(context.packageName, R.layout.widget_lyrics)
                views.setTextViewText(R.id.widget_title, state.title ?: context.getString(R.string.widget_not_playing))
                views.setTextViewText(R.id.widget_artist, state.artist ?: context.getString(R.string.app_name))

                val cover = state.art?.takeIf { !it.isRecycled }
                if (cover != null) {
                    views.setImageViewBitmap(R.id.widget_album_art, CassetteWidgetProvider.roundedBitmap(cover))
                    views.setInt(R.id.widget_album_art, "setBackgroundResource", 0)
                } else {
                    views.setImageViewResource(R.id.widget_album_art, R.drawable.cat_black_cassette)
                    views.setInt(R.id.widget_album_art, "setBackgroundResource", R.drawable.bg_cassette_window)
                }

                views.setImageViewResource(
                    R.id.widget_btn_play_pause,
                    if (state.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
                )
                CassetteWidgetProvider.savedAccent(context)?.let { accent ->
                    views.setInt(R.id.widget_btn_play_pause, "setColorFilter", accent)
                    views.setInt(R.id.widget_play_ring, "setColorFilter", accent)
                }
                views.setOnClickPendingIntent(android.R.id.background, CassetteWidgetProvider.openAppIntent(context))
                views.setOnClickPendingIntent(
                    R.id.widget_btn_play_pause,
                    CassetteWidgetProvider.mediaButtonIntent(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_prev,
                    CassetteWidgetProvider.actionIntent(context, WidgetActionReceiver.ACTION_PREVIOUS)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_next,
                    CassetteWidgetProvider.actionIntent(context, WidgetActionReceiver.ACTION_NEXT)
                )

                val body = state.body
                views.setViewVisibility(R.id.widget_lyrics_now, visibleIf(body is LyricsBody.Line))
                views.setViewVisibility(R.id.widget_lyrics_list, visibleIf(body is LyricsBody.Full))
                views.setViewVisibility(R.id.widget_lyrics_message, visibleIf(body is LyricsBody.Message))
                when (body) {
                    is LyricsBody.Message -> {
                        views.setTextViewText(R.id.widget_lyrics_message, context.getString(body.text))
                        bindNote(context, views, null)
                    }
                    is LyricsBody.Line -> {
                        bindLine(context, views, body)
                        bindNote(context, views, body.note)
                    }
                    is LyricsBody.Full -> {
                        bindList(context, views, appWidgetId)
                        if (scrollToTop) views.setScrollPosition(R.id.widget_lyrics_list, 0)
                        bindNote(context, views, body.note)
                    }
                }
                manager.updateAppWidget(appWidgetId, views)
            }
        }

        private fun bindLine(context: Context, views: RemoteViews, line: LyricsBody.Line) {
            views.setTextViewText(R.id.widget_lyrics_current, line.current)
            views.setTextViewText(R.id.widget_lyrics_translation, line.translation.orEmpty())
            views.setViewVisibility(R.id.widget_lyrics_translation, visibleIf(line.translation != null))
            views.setTextColor(R.id.widget_lyrics_translation, translationColor(context))
            views.setTextViewText(R.id.widget_lyrics_next, line.next.orEmpty())
        }

        private fun bindNote(context: Context, views: RemoteViews, note: Int?) {
            views.setViewVisibility(R.id.widget_lyrics_note, visibleIf(note != null))
            if (note != null) views.setTextViewText(R.id.widget_lyrics_note, context.getString(note))
        }

        private fun bindList(context: Context, views: RemoteViews, appWidgetId: Int) {
            val adapter = Intent(context, LyricsListService::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            // Android tells adapters apart by their address, not their extras.
            adapter.data = Uri.parse(adapter.toUri(Intent.URI_INTENT_SCHEME))
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.widget_lyrics_list, adapter)
            // Rows fill in this intent, which is why it has to be mutable.
            val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            views.setPendingIntentTemplate(
                R.id.widget_lyrics_list,
                PendingIntent.getActivity(
                    context,
                    1,
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or mutable
                )
            )
        }

        private fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.GONE
    }
}
