package org.bakimgunlugu.desktop

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Frame
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.BorderFactory
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.SwingWorker
import javax.swing.UIManager
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.SourceDraft
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Vendor
import org.bakimgunlugu.core.tr

/** Sensörün kaynağı veya kişisel günlüğün ekran kodu. Bağlanılmadan hiçbir yerde değer görünmez. */
class ConnectDialog(owner: Frame?, private val feed: Feed, private val done: () -> Unit) : JDialog(owner, tr("Canlı şeker bağlantısı"), true) {
    /** null: kişisel günlük. Canlı olmayan kaynaklar listede yoktur. */
    private class Way(val vendor: Vendor?) {
        override fun toString() = vendor?.title ?: tr("Kişisel günlük (ekran kodu)")
    }

    private val ways = (Vendor.entries.filter { it != Vendor.TANDEM && it != Vendor.GLOOKO }.map(::Way) + Way(null)).toTypedArray()
    private val way = JComboBox(ways)
    private val first = JTextField(24)
    private val code = JTextField(24)
    private val secret = JPasswordField(24)
    private val region = JComboBox<String>()
    private val name = JTextField(24)
    private val form = JPanel(GridBagLayout())
    private val note = words()
    private val problem = words().apply { foreground = UIManager.getColor("Label.foreground") }
    private val connect = JButton(tr("Bağlan"))
    private val vendor get() = (way.selectedItem as Way).vendor

    init {
        val saved = feed.saved
        setIconImage(appIcon(Look(saved.design)))
        way.selectedItem = ways.first { it.vendor == (if (saved.screen != null) null else saved.source?.login?.vendor ?: Vendor.DEXCOM) }
        way.addActionListener { fill() }
        connect.addActionListener { start() }
        rootPane.defaultButton = connect
        val buttons = JPanel(FlowLayout(FlowLayout.TRAILING))
        if (feed.connected) buttons.add(JButton(tr("Bağlantıyı kes")).apply {
            addActionListener {
                if (JOptionPane.showConfirmDialog(this@ConnectDialog, tr("Bağlantı kesilsin mi?"), title, JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                    work { feed.disconnect(); true }
                }
            }
        })
        buttons.add(JButton(tr("Vazgeç")).apply { addActionListener { dispose() } })
        buttons.add(connect)
        contentPane = JPanel(BorderLayout(0, 12)).apply {
            border = BorderFactory.createEmptyBorder(16, 18, 12, 18)
            add(form, BorderLayout.CENTER)
            add(buttons, BorderLayout.SOUTH)
        }
        fill()
    }

    private fun words() = JTextArea().apply {
        isEditable = false
        isFocusable = false
        isOpaque = false
        lineWrap = true
        wrapStyleWord = true
        font = UIManager.getFont("Label.font")
        columns = 38
    }

    private fun fill() {
        val vendor = vendor
        val saved = feed.saved
        form.removeAll()
        var row = 0
        fun add(part: JComponent, x: Int, wide: Int = 1) = form.add(part, GridBagConstraints().apply {
            gridx = x; gridy = row; gridwidth = wide; fill = GridBagConstraints.HORIZONTAL; anchor = GridBagConstraints.LINE_START
            weightx = if (x == 1) 1.0 else 0.0; insets = Insets(4, 0, 4, if (x == 0 && wide == 1) 12 else 0)
        })
        fun field(label: String, part: JComponent) {
            add(JLabel(label).apply { labelFor = part }, 0)
            add(part, 1)
            row++
        }
        field(tr("Sensör / hesap"), way)
        problem.text = ""
        if (vendor == null) {
            first.text = saved.screen?.address.orEmpty()
            code.text = saved.screen?.code.orEmpty()
            secret.text = ""
            field(tr("Günlüğün adresi"), first)
            field(tr("Güvenlik kodu (evdeki sunucuda)"), code)
            field(tr("Ekran kodu"), secret)
            note.text = tr("Ekran kodunu günlük sahibi web'de Paylaşım sekmesindeki \"Televizyon bağla\" ile alır. Bu bilgisayar yalnız şekeri okur; değer, telefon günlüğe ölçüm yazdıkça yenilenir.")
        } else {
            val draft = SourceDraft.of(saved.source).choose(vendor)
            first.text = draft.account
            secret.text = ""
            name.text = draft.name
            field(tr("İsim"), name)
            field(if (vendor == Vendor.NIGHTSCOUT) tr("Site adresi") else if (vendor == Vendor.DEXCOM) tr("E-posta veya kullanıcı adı") else tr("E-posta"), first)
            field(if (vendor == Vendor.NIGHTSCOUT) tr("Erişim anahtarı") else tr("Şifre"), secret)
            if (vendor.regions.isNotEmpty()) {
                region.model = DefaultComboBoxModel(vendor.regions.map(DexcomRegion::title).toTypedArray())
                region.selectedIndex = vendor.regions.indexOf(draft.region).coerceAtLeast(0)
                field(tr("Bölge"), region)
            }
            note.text = listOfNotNull(vendor.intro, vendor.untriedNote, vendor.loginNote, tr("Giriş bilgisi yalnız bu bilgisayarda, şifrelenmiş olarak saklanır ve yalnız seçtiğiniz kaynağa gönderilir.")).joinToString("\n\n")
        }
        add(note, 0, 2)
        row++
        add(problem, 0, 2)
        size = Dimension(520, 200)
        pack()
        // Sarılan yazının yüksekliği ancak genişlik belli olunca hesaplanır.
        pack()
        form.repaint()
    }

    private fun start() {
        val vendor = vendor
        val password = String(secret.password)
        if (vendor == null) {
            val (address, server) = first.text to code.text
            if (address.isBlank() || password.isBlank()) return tell(tr("Adresi ve ekran kodunu yazın."))
            work { feed.pair(address, server, password); true }
        } else {
            val draft = SourceDraft.of(feed.saved.source).choose(vendor)
                .copy(name = name.text, account = first.text, secret = password, region = vendor.regions.getOrNull(region.selectedIndex) ?: DexcomRegion.OUTSIDE_US)
            if (!draft.complete) return tell(tr("Hesabı ve şifreyi yazın."))
            work(vendor) { feed.connect(draft, ::ask) }
        }
    }

    /** Arka plan iş parçacığından çağrılır. */
    private fun ask(people: List<SourceLogin>): SourceLogin? {
        var chosen: SourceLogin? = null
        SwingUtilities.invokeAndWait {
            val names = people.map { it.person.orEmpty() }
            val at = JOptionPane.showOptionDialog(this, tr("Kimin değeri gösterilsin?"), title, JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, names.toTypedArray(), null)
            chosen = people.getOrNull(at)
        }
        return chosen
    }

    private fun tell(text: String) {
        problem.text = text
        pack()
    }

    private fun work(vendor: Vendor? = null, action: () -> Boolean) {
        connect.isEnabled = false
        connect.text = tr("Bağlanılıyor…")
        object : SwingWorker<Boolean, Unit>() {
            override fun doInBackground() = action()
            override fun done() {
                connect.isEnabled = true
                connect.text = tr("Bağlan")
                val result = runCatching { get() }
                result.onSuccess {
                    if (!it) return
                    dispose()
                    this@ConnectDialog.done()
                }.onFailure { e ->
                    val cause = e.cause ?: e
                    tell(when (cause) {
                        is SourceException -> cause.error.text(vendor!!)
                        is DiaryException -> cause.message
                        is IllegalArgumentException -> cause.message.orEmpty()
                        else -> tr("Giriş bu bilgisayara kaydedilemedi. Yeniden deneyin.")
                    })
                }
            }
        }.execute()
    }
}
