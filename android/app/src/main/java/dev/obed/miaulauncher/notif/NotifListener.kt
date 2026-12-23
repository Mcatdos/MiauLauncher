package dev.obed.miaulauncher.notif

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.CopyOnWriteArraySet

data class NotifItem(
    val key: String,
    val pkg: String,
    val title: String,
    val text: String,
    val time: Long,
    val isMessage: Boolean,
    val intent: PendingIntent?,
    val icon: Icon?,
)

/** Estado de notificaciones compartido con widgets y puntos de aviso en íconos. */
object NotifStore {
    @Volatile var items: List<NotifItem> = emptyList(); private set
    @Volatile var counts: Map<String, Int> = emptyMap(); private set
    @Volatile var connected = false
    /** false tras conectar: el primer estado se avisa siempre (los widgets muestran «sin acceso» hasta entonces). */
    @Volatile var announced = false
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun observe(l: () -> Unit) = listeners.add(l)
    fun forget(l: () -> Unit) = listeners.remove(l)

    fun hasAccess(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    fun publish(sbns: Array<StatusBarNotification>) {
        val list = ArrayList<NotifItem>()
        val c = HashMap<String, Int>()
        for (s in sbns) {
            val n = s.notification
            val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
            val summary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
            if (ongoing) continue
            if (!summary) c[s.packageName] = (c[s.packageName] ?: 0) + 1
            if (summary) continue
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
            val last = style?.messages?.lastOrNull()
            val extras = n.extras
            val title = last?.person?.name?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = last?.text?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            if (title.isEmpty() && text.isEmpty()) continue
            list += NotifItem(
                key = s.key, pkg = s.packageName, title = title, text = text, time = s.postTime,
                isMessage = style != null || n.category == Notification.CATEGORY_MESSAGE,
                intent = n.contentIntent, icon = n.smallIcon,
            )
        }
        list.sortByDescending { it.time }
        // Barras de progreso y reproductores avisan varias veces por segundo sin cambiar nada de lo que se muestra.
        fun sig(l: List<NotifItem>) = l.map { listOf(it.key, it.title, it.text, it.time) }
        val same = c == counts && sig(list) == sig(items)
        items = list
        counts = c
        if (same && announced) return
        announced = true
        main.post { listeners.forEach { it() } }
    }
}

class NotifListener : NotificationListenerService() {
    override fun onListenerConnected() {
        NotifStore.connected = true
        NotifStore.announced = false
        refresh()
    }

    override fun onListenerDisconnected() {
        NotifStore.connected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refresh()

    // Pedir todas las notificaciones al sistema es caro: fuera del hilo de la interfaz y como mucho 4 veces por segundo.
    private val thread = HandlerThread("miau-notif").apply { start() }
    private val work = Handler(thread.looper)
    private val task = Runnable { NotifStore.publish(runCatching { activeNotifications }.getOrNull() ?: emptyArray()) }

    private fun refresh() { if (!work.hasCallbacks(task)) work.postDelayed(task, 250) }

    override fun onDestroy() { thread.quitSafely(); super.onDestroy() }
}
