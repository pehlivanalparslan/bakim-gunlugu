package org.bakimgunlugu.desktop

import java.awt.CheckboxMenuItem
import java.awt.GraphicsEnvironment
import java.awt.Menu
import java.awt.MenuItem
import java.awt.MouseInfo
import java.awt.Point
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JFrame
import javax.swing.JWindow
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.UIManager
import org.bakimgunlugu.core.Language
import org.bakimgunlugu.core.SharedDesigns
import org.bakimgunlugu.core.tr

fun main() {
    // Mac: Dock'ta simge çıkmaz; menü çubuğundaki yazı açık ve koyu görünüme uyar.
    System.setProperty("apple.awt.UIElement", "true")
    System.setProperty("apple.awt.enableTemplateImages", "true")
    SwingUtilities.invokeLater {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        Desk(Feed(Store.ofSystem())).start()
    }
}

/** Menü çubuğu veya sistem tepsisi simgesi, büyük pencere ve isteğe bağlı küçük pencere. Alarm vermez. */
class Desk(private val feed: Feed) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "okuma").apply { isDaemon = true } }
    private val reading = AtomicBoolean()
    private val large = GlanceView(chart = true)
    private val small = GlanceView(chart = false)
    private val window = JFrame().apply { contentPane = large }
    private val mini = JWindow().apply {
        contentPane = small
        isAlwaysOnTop = true
        // Başka pencerede yazı yazılırken odağı almaz.
        focusableWindowState = false
    }
    private var icon: TrayIcon? = null
    private var drawn: Any? = null
    private val status = MenuItem().apply { isEnabled = false }

    fun start() {
        Language.use(feed.saved.language)
        if (SystemTray.isSupported()) icon = TrayIcon(image(), "", menu()).apply {
            isImageAutoSize = true
            addActionListener { open() }
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) { if (!isMac && e.button == MouseEvent.BUTTON1) open() }
            })
            SystemTray.getSystemTray().add(this)
        }
        drag()
        window.pack()
        // Simge alanı olmayan Linux masaüstünde pencere kapanınca uygulama da kapanır.
        window.defaultCloseOperation = if (icon == null) JFrame.EXIT_ON_CLOSE else JFrame.HIDE_ON_CLOSE
        window.setLocationRelativeTo(null)
        mini.pack()
        GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds.let { mini.setLocation(it.x + it.width - mini.width - 24, it.y + 24) }
        show()
        if (icon == null) open()
        if (!feed.connected) connect()
        // Kaynağa yalnız zamanı gelince sorulur; her vuruşta yaş ve "Güncel değil" yenilenir.
        Timer(5_000) { tick() }.apply { initialDelay = 0 }.start()
    }

    private fun tick() {
        show()
        if (!feed.due || !reading.compareAndSet(false, true)) return
        worker.execute {
            try { feed.poll() } finally { reading.set(false) }
            SwingUtilities.invokeLater(::show)
        }
    }

    private fun show() {
        val shown = feed.shown()
        val look = Look(feed.saved.design)
        listOf(large, small).forEach { it.look = look; it.shown = shown }
        window.title = tr("Canlı şeker")
        // Görev çubuğundaki simge değeri göstermez.
        window.iconImage = appIcon(look)
        mini.isVisible = feed.saved.mini && feed.connected
        val tip = tip(shown)
        status.label = tip
        icon?.toolTip = tip
        // Aynı simge yeniden çizilince menü çubuğu titrer.
        val key = listOf(trayText(shown), feed.saved.design)
        if (key != drawn) icon?.image = image()
        drawn = key
    }

    private fun image() = feed.shown().let { if (isMac) menuBarImage(it) else trayImage(it, Look(feed.saved.design), 32) }

    private fun open() {
        window.isVisible = true
        window.toFront()
    }

    private fun connect() = ConnectDialog(window.takeIf { it.isVisible }, feed) { rebuild(); tick() }.run {
        setLocationRelativeTo(null)
        isVisible = true
    }

    private fun rebuild() {
        icon?.popupMenu = menu()
        show()
    }

    private fun change(change: (Saved) -> Saved) {
        // Ayar kaydedilemezse menü eski haline döner.
        runCatching { feed.change(change) }
        rebuild()
    }

    private fun menu(): PopupMenu = PopupMenu().apply {
        fun item(text: String, action: () -> Unit) = add(MenuItem(text).apply { addActionListener { action() } })
        fun check(text: String, on: Boolean, action: (Boolean) -> Unit) = CheckboxMenuItem(text, on).apply { addItemListener { action(!on) } }
        add(status)
        addSeparator()
        item(tr("Pencereyi aç")) { open() }
        add(check(tr("Küçük pencere her zaman üstte"), feed.saved.mini) { on -> change { it.copy(mini = on) } })
        add(check(tr("Değeri gizle"), feed.saved.hidden) { on -> change { it.copy(hidden = on) } })
        add(Menu(tr("Görünüm")).apply {
            val now = feed.saved.design.ifEmpty { SharedDesigns.names.first() }
            SharedDesigns.names.forEach { name -> add(check(SharedDesigns.title(name), name == now) { change { it.copy(design = name) } }) }
        })
        // Dillerin adı çevrilmez; kişi kendi dilini her durumda tanır.
        add(Menu(if (Language.code == "en") tr("Dil") else "${tr("Dil")} · Language").apply {
            Language.choices.forEach { choice -> add(check(choice.name, choice.code == Language.code) { Language.use(choice.code); change { it.copy(language = choice.code) } }) }
        })
        item(tr("Bağlantı") + "…") { connect() }
        addSeparator()
        item(tr("Çık")) { System.exit(0) }
    }

    /** Başlığı olmayan küçük pencere tutulup taşınır; çift tıklayınca büyüğü açılır. */
    private fun drag() {
        var from: Point? = null
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) { from = e.point }
            override fun mouseDragged(e: MouseEvent) {
                val at = MouseInfo.getPointerInfo()?.location ?: return
                from?.let { mini.setLocation(at.x - it.x, at.y - it.y) }
            }
            override fun mouseClicked(e: MouseEvent) { if (e.clickCount == 2) open() }
        }
        small.addMouseListener(mouse)
        small.addMouseMotionListener(mouse)
    }
}
