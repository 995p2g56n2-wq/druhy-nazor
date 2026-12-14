package cz.druhynazor

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import cz.druhynazor.Ui.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Od rodiny: fotka, hlasový nebo psaný vzkaz přes celou obrazovku, nahlas.
 * Senior odpoví srdíčkem nebo zavolá. Dole je album všeho, co přišlo za posledních 30 dní.
 */
class FamilyMailActivity : SeniorActivity() {

    private lateinit var speaker: Speaker
    private var player: MediaPlayer? = null
    /** Hlasový vzkaz dohrál do konce (další zmáčknutí ho pustí od začátku). */
    private var voiceDone = false
    /** Jedno velké tlačítko pro vzkaz i video: Pustit / Pozastavit / Pokračovat (Staňa 14. 12.). */
    private var playBtn: android.widget.Button? = null
    /** Video přehrává ExoPlayer: starý přehrávač Androidu se u videí z prohlížeče sekal a zamrzal. */
    private var video: ExoPlayer? = null
    // Ztlumit: vzkaz i video hrají dál, jen potichu (a po zapnutí zvuku je zase slyšet)
    private val muteListener = Mute.listen { muted ->
        val v = if (muted) 0f else 1f
        try { player?.setVolume(v, v) } catch (_: Exception) { }
        video?.volume = v
    }
    private var currentId: String? = null
    private var album = false
    /** Společné vlákno celé rodiny (Mezi námi). */
    private var threadOpen = false
    /** Otevřeno a nic nového nečeká: nahoře velké „Nic nového“. */
    private var nothingNew = false
    private var offline = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(i: Intent?) {
        FamilyMail.clearNotification(this)
        FamilyMail.markOpened(this)
        album = i?.getBooleanExtra(EXTRA_ALBUM, false) == true
        val items = FamilyMail.items(this)
        currentId = i?.getStringExtra(EXTRA_ID) ?: items.firstOrNull { !it.seen }?.id
        // Nic nového k prohlédnutí, ale rodina napsala do společného vlákna: ukázat rovnou vlákno
        threadOpen = i?.getBooleanExtra(EXTRA_THREAD, false) == true ||
            (!album && currentId == null && FamilyMail.threadUnseen(this).isNotEmpty())
        if (threadOpen) currentId = null
        nothingNew = currentId == null && !threadOpen
        offline = false
        if (currentId == null) album = true
        render(speak = true)
        // Když je otevřené, podívat se rovnou na server, jestli něco nepřibylo
        FamilyMail.checkNow(this) { n ->
            if (isFinishing) return@checkNow
            when {
                n > 0 && threadOpen -> Ui.whenIdle(this) { if (threadOpen) render(speak = false, keep = true) }
                n > 0 && nothingNew -> {
                    // Mezitím něco přišlo: rovnou to ukázat
                    val fresh = FamilyMail.items(this).firstOrNull { !it.seen }
                    nothingNew = false
                    if (fresh != null) { currentId = fresh.id; album = false; render(speak = true) }
                    else render(speak = false, keep = true)
                }
                n > 0 && album -> Ui.whenIdle(this) { if (album) render(speak = false, keep = true) }
                n < 0 && nothingNew && album -> { offline = true; render(speak = false, keep = true) }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        speaker.stop()
        try { player?.pause() } catch (_: Exception) { }
        video?.pause()
        Playback.stopped()
        if (video == null) voiceLabel()
    }

    override fun onDestroy() {
        player?.release(); player = null
        video?.release(); video = null
        speaker.shutdown()
        super.onDestroy()
    }

    override val innerStep: Boolean get() = !album || threadOpen

    @Deprecated("Activity API")
    override fun onBackPressed() {
        if (threadOpen) { speaker.stop(); threadOpen = false; album = true; render(speak = false) }
        else if (!album) { stopPlayer(); album = true; render(speak = false) }
        else { @Suppress("DEPRECATION") super.onBackPressed() }
    }

    private fun stopPlayer() {
        player?.release(); player = null
        video?.release(); video = null
        Playback.stopped()
    }

    private fun render(speak: Boolean, keep: Boolean = false) {
        playBtn = null
        val root = Ui.column(this, 20, 16).apply { setBackgroundColor(Ui.BG) }
        val item = if (album) null else FamilyMail.items(this).firstOrNull { it.id == currentId }
        if (threadOpen) threadScreen(root, speak)
        else if (item == null) albumScreen(root, speak) else itemScreen(root, item, speak)
        Ui.show(this, root, keep = keep)
    }

    /** Obraz videa vměstnat do rámečku bez roztažení (na šířku i na výšku natočené). */
    private fun fit(frame: FrameLayout, surface: SurfaceView, size: VideoSize) {
        if (size.width <= 0 || size.height <= 0) return
        frame.post {
            val fw = frame.width; val fh = frame.height
            if (fw <= 0 || fh <= 0) return@post
            val ratio = size.width * size.pixelWidthHeightRatio / size.height
            var w = fw; var h = (fw / ratio).toInt()
            if (h > fh) { h = fh; w = (fh * ratio).toInt() }
            surface.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }
    }

    // ---------- Jedna věc ----------

    private fun itemScreen(root: LinearLayout, item: MailItem, speak: Boolean) {
        FamilyMail.markSeen(this, item.id)
        val heading = when {
            item.isPhoto -> "📷 Fotka"
            item.isVoice -> "🎤 Hlasový vzkaz"
            item.isVideo -> "🎬 Video"
            else -> "✍️ Vzkaz"
        }
        root.addView(Ui.text(this, heading, 30f, bold = true, center = true))
        root.addView(Ui.text(this, "Posílá ${item.from}, ${day(item.time)}", 22f, center = true, color = Ui.MUTED))

        if (item.isPhoto) {
            val f = FamilyMail.file(this, item.id)
            val bmp = if (f.exists()) decode(f.path) else null
            if (bmp != null) {
                root.addView(ImageView(this).apply {
                    setImageBitmap(bmp)
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            } else root.addView(Ui.text(this, "Fotku se nepodařilo otevřít.", 20f, center = true, color = Ui.WARN))
        }
        if (item.isVideo) {
            val f = FamilyMail.file(this, item.id)
            if (f.exists()) {
                stopPlayer()
                val frame = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
                val surface = SurfaceView(this)
                frame.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
                val p = ExoPlayer.Builder(this).build().apply {
                    setVideoSurfaceView(surface)
                    setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
                    repeatMode = Player.REPEAT_MODE_OFF
                    volume = if (Mute.on(this@FamilyMailActivity)) 0f else 1f
                    addListener(object : Player.Listener {
                        override fun onVideoSizeChanged(size: VideoSize) = fit(frame, surface, size)
                        override fun onPlaybackStateChanged(state: Int) = videoLabel()
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            videoLabel()
                            if (isPlaying) {
                                val left = if (duration > 0) duration - currentPosition else 3 * 60_000L
                                Playback.playing(left + 5_000L)
                            } else Playback.stopped()
                        }
                        override fun onPlayerError(error: PlaybackException) {
                            android.widget.Toast.makeText(this@FamilyMailActivity, "Video se nepodařilo přehrát.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    })
                    prepare()
                }
                video = p
                frame.setOnClickListener { toggleVideo() }
                // Výška podle šířky displeje (16:9 se vejde, na výšku natočené se zmenší)
                val h = (resources.displayMetrics.heightPixels * 0.55).toInt()
                root.addView(frame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h).apply { gravity = Gravity.CENTER })
                playBtn = Ui.button(this, "▶  Pustit", sp = 26f) { toggleVideo() }.apply { minHeight = dp(110) }
                root.addView(playBtn)
                videoLabel()
            } else root.addView(Ui.text(this, "Video se nepodařilo otevřít.", 20f, center = true, color = Ui.WARN))
        }
        if (item.caption.isNotBlank()) {
            val card = Ui.card(this)
            card.addView(Ui.text(this, item.caption, if (item.kind == "text") 30f else 26f, bold = item.kind == "text"))
            root.addView(card)
        }
        if (item.isVoice) {
            playBtn = Ui.button(this, "▶  Pustit", sp = 26f) { toggleVoice(item) }.apply { minHeight = dp(110) }
            root.addView(playBtn)
            voiceLabel()
        }

        // Odpověď
        if (item.heart) {
            root.addView(Ui.text(this, "❤️ Srdíčko odešlo.", 24f, bold = true, center = true, color = Ui.OK))
        } else {
            root.addView(Ui.button(this, "❤️  Poslat srdíčko", Ui.CARD, Ui.BAD, sp = 26f) {
                FamilyMail.markSeen(this, item.id, heart = true)
                speaker.say("Srdíčko odešlo.")
                render(speak = false)
            }.apply { minHeight = dp(100) })
        }
        val contact = Prefs(this).familyContacts.firstOrNull { it.name.equals(item.from, ignoreCase = true) }
        if (contact != null) {
            root.addView(Ui.button(this, "📞  Zavolat: ${contact.name}", Ui.OK, sp = 24f) {
                stopPlayer()
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Family.cleanNumber(contact.phone))))
            }.apply { minHeight = dp(90) })
            replyBox(root, item, contact)
        }
        val next = FamilyMail.items(this).firstOrNull { !it.seen && it.id != item.id }
        if (next != null) {
            root.addView(Ui.button(this, "Další ▶", sp = 24f) { stopPlayer(); currentId = next.id; render(speak = true) })
        }
        root.addView(Ui.button(this, "🖼️  Všechno od rodiny", Ui.CARD, Ui.ACCENT, sp = 19f) {
            stopPlayer(); album = true; render(speak = false)
        })
        // Smazat (Staňa 13. 12.: třeba něco tajného). Zmizí z telefonu i ze stránky rodiny.
        root.addView(Ui.button(this, "🗑️  Smazat", Ui.CARD, Ui.BAD, sp = 20f) {
            speaker.stop()
            Ui.confirm(this, "Smazat to? Zmizí z telefonu i u rodiny.", "Ano, smazat") {
                stopPlayer()
                FamilyMail.delete(this, item.id)
                speaker.say("Smazáno.")
                android.widget.Toast.makeText(this, "Smazáno.", android.widget.Toast.LENGTH_SHORT).show()
                val after = FamilyMail.items(this).firstOrNull { !it.seen }
                if (after != null) { currentId = after.id; render(speak = true) } else { album = true; render(speak = false) }
            }
        }.apply { minHeight = dp(80) })
        root.addView(Ui.button(this, "Zavřít", Ui.BG, Ui.MUTED, sp = 18f) { finish() })

        if (speak && (item.isVoice || item.isVideo)) {
            // Hlasový vzkaz a video hned hrají, bez ohlášení (Staňa 13. 12.: ohlášení se v půlce usekne a mate)
            speaker.stop()
            if (item.isVoice) play(item) else video?.play()
        } else if (speak) {
            val what = when {
                item.isPhoto -> "Fotka. Posílá ${item.from}. ${item.caption}"
                item.isVoice -> "Hlasový vzkaz. Posílá ${item.from}."
                item.isVideo -> "Video. Posílá ${item.from}. ${item.caption}"
                else -> "Vzkaz. Posílá ${item.from}. ${item.caption}"
            }
            speaker.say(what)
        }
    }

    /**
     * Odepsat (Staňa 6. 12.: pro zdatnější babičky). Krátká SMS tomu, kdo to poslal. Stojí jednu až dvě SMS,
     * proto bez háčků (SmsText.clean) a nejvýš 2 části.
     */
    private var replyOpenFor: String? = null
    private fun replyBox(root: LinearLayout, item: MailItem, contact: FamilyContact) {
        if (replyOpenFor != item.id) {
            root.addView(Ui.button(this, "✍️  Odepsat", Ui.CARD, Ui.ACCENT, sp = 22f) {
                speaker.stop(); replyOpenFor = item.id; render(speak = false, keep = true)
            })
            return
        }
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Napište ${contact.name} odpověď:", 22f, bold = true))
        val input = Ui.input(this, "", "Třeba: Děkuju, moc se těším.", multi = true)
        card.addView(input)
        card.addView(Ui.button(this, "Odeslat", Ui.OK, sp = 22f) { btn ->
            val t = input.text.toString().trim()
            if (t.isEmpty()) { android.widget.Toast.makeText(this@FamilyMailActivity, "Nejdřív něco napište.", android.widget.Toast.LENGTH_LONG).show(); return@button }
            btn.isEnabled = false
            Family.sendSms(this, contact.phone, t, maxParts = 2, quick = true) { ok ->
                replyOpenFor = null
                val msg = if (ok) "Odpověď odešla." else "Odpověď se nepodařilo poslat."
                speaker.say(msg)
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
                render(speak = false, keep = true)
            }
        })
        card.addView(Ui.button(this, "Zrušit", Ui.BG, Ui.MUTED, sp = 17f) { replyOpenFor = null; render(speak = false, keep = true) })
        root.addView(card)
    }

    private fun toggleVoice(item: MailItem) {
        val p = player
        if (p == null || voiceDone) { play(item); return }
        try {
            if (p.isPlaying) {
                p.pause()
                Playback.stopped()
            } else {
                speaker.stop()
                p.start()
                Playback.playing((p.duration - p.currentPosition).toLong() + 5_000L)
            }
        } catch (e: Exception) { play(item); return }
        voiceLabel()
    }

    private fun voiceLabel() {
        val p = player
        val playing = try { p?.isPlaying == true } catch (_: Exception) { false }
        playBtn?.text = when {
            playing -> "⏸  Pozastavit"
            p == null -> "▶  Pustit"
            voiceDone -> "▶  Pustit znovu"
            else -> "▶  Pokračovat"
        }
    }

    private fun toggleVideo() {
        val p = video ?: return
        when {
            p.isPlaying -> p.pause()
            p.playbackState == Player.STATE_ENDED -> { speaker.stop(); p.seekTo(0); p.play() }
            else -> { speaker.stop(); p.play() }
        }
    }

    private fun videoLabel() {
        val p = video ?: return
        playBtn?.text = when {
            p.isPlaying -> "⏸  Pozastavit"
            p.playbackState == Player.STATE_ENDED -> "▶  Pustit znovu"
            p.currentPosition > 0 -> "▶  Pokračovat"
            else -> "▶  Pustit"
        }
    }

    private fun play(item: MailItem) {
        speaker.stop()
        stopPlayer()
        voiceDone = false
        val f = FamilyMail.file(this, item.id)
        if (!f.exists()) return
        try {
            player = MediaPlayer().apply {
                setDataSource(f.path)
                setOnCompletionListener { voiceDone = true; Playback.stopped(); voiceLabel() }
                prepare()
                if (Mute.on(this@FamilyMailActivity)) setVolume(0f, 0f)
                start()
                Playback.playing(duration.toLong() + 5_000L)
            }
            voiceLabel()
        } catch (e: Exception) {
            Playback.stopped()
            voiceLabel()
            android.util.Log.w("DruhyNazor", "Od rodiny: vzkaz nejde přehrát", e)
            android.widget.Toast.makeText(this@FamilyMailActivity, "Vzkaz se nepodařilo přehrát.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun decode(path: String): android.graphics.Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > 1600) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (e: Exception) { null }

    private fun day(t: Long): String {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US)
        val now = Date()
        return when (today.format(Date(t))) {
            today.format(now) -> "dnes v " + SimpleDateFormat("H:mm", Locale("cs")).format(Date(t))
            today.format(Date(now.time - 24 * 3600 * 1000)) -> "včera"
            else -> SimpleDateFormat("d. M.", Locale("cs")).format(Date(t))
        }
    }

    // ---------- Společné vlákno celé rodiny ----------

    private var writing = false

    private fun threadScreen(root: LinearLayout, speak: Boolean) {
        val fresh = FamilyMail.threadUnseen(this)
        FamilyMail.markThreadSeen(this)
        val msgs = FamilyMail.thread(this).sortedByDescending { it.seq }
        root.addView(Ui.text(this, "💬 Celá rodina", 32f, bold = true, center = true))
        root.addView(Ui.text(this, "Co tady napíšete, uvidí všichni z rodiny.", 20f, center = true, color = Ui.MUTED))

        val newest = msgs.firstOrNull()
        if (newest == null) {
            root.addView(Ui.text(this, "Zatím tu nic není. Napište rodině první.", 24f, center = true))
        } else root.addView(bubble(newest, big = true))

        // Odpověď jedním ťuknutím
        if (writing) {
            val card = Ui.card(this)
            card.addView(Ui.text(this, "Napište celé rodině:", 22f, bold = true))
            val input = Ui.input(this, "", "Třeba: Mám se dobře, těším se na vás.", multi = true)
            card.addView(input)
            card.addView(Ui.button(this, "Odeslat", Ui.OK, sp = 24f) { btn ->
                val t = input.text.toString().trim()
                if (t.isEmpty()) { android.widget.Toast.makeText(this@FamilyMailActivity, "Nejdřív něco napište.", android.widget.Toast.LENGTH_LONG).show(); return@button }
                btn.isEnabled = false
                send(t)
            }.apply { minHeight = dp(90) })
            card.addView(Ui.button(this, "Zrušit", Ui.BG, Ui.MUTED, sp = 18f) { writing = false; render(speak = false, keep = true) })
            root.addView(card)
        } else {
            root.addView(Ui.button(this, "❤️  Poslat srdíčko", Ui.CARD, Ui.BAD, sp = 26f) { send("❤️") }.apply { minHeight = dp(100) })
            for (q in QUICK) root.addView(Ui.button(this, q, Ui.CARD, Ui.ACCENT, sp = 24f) { send(q.substringAfter("  ")) }.apply { minHeight = dp(90) })
            root.addView(Ui.button(this, "✍️  Napsat vlastní vzkaz", Ui.CARD, Ui.ACCENT, sp = 22f) {
                speaker.stop(); writing = true; render(speak = false, keep = true)
            })
        }

        if (msgs.size > 1) {
            root.addView(Ui.text(this, "Starší vzkazy", 22f, bold = true))
            for (m in msgs.drop(1).take(30)) root.addView(bubble(m, big = false))
        }
        root.addView(Ui.button(this, "⬅  Všechno od rodiny", Ui.CARD, Ui.ACCENT, sp = 19f) {
            speaker.stop(); threadOpen = false; album = true; render(speak = false)
        })
        root.addView(Ui.button(this, "Zavřít", Ui.BG, Ui.MUTED, sp = 18f) { finish() })

        if (speak) {
            val read = fresh.ifEmpty { listOfNotNull(newest) }.takeLast(5)
            speaker.say(if (read.isEmpty()) "Celá rodina. Zatím tu nic není. Můžete rodině napsat první."
                else read.joinToString(" ") { (if (it.mine) "Vy: " else "Píše ${it.from}: ") + spoken(it.text) })
        }
    }

    private fun spoken(t: String) = if (t.trim() == "❤️") "srdíčko." else t

    private fun bubble(m: ThreadMsg, big: Boolean): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(if (m.mine) Ui.OK_SOFT else Ui.CARD, 18, this@FamilyMailActivity, Ui.LINE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(Ui.text(this, (if (m.mine) "Vy" else m.from) + ", " + day(m.time), if (big) 20f else 18f, color = Ui.MUTED))
        card.addView(Ui.text(this, m.text, if (big) 30f else 24f, bold = big))
        card.setOnClickListener { speaker.say((if (m.mine) "Vy: " else "Píše ${m.from}: ") + spoken(m.text)) }
        return card
    }

    private fun send(text: String) {
        speaker.stop()
        FamilyMail.sendToThread(this, text) { ok ->
            if (isFinishing) return@sendToThread
            val msg = if (ok) "Odešlo celé rodině." else "Nepodařilo se poslat. Je telefon na internetu?"
            speaker.say(msg)
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
            if (ok) writing = false
            render(speak = false, keep = true)
        }
    }

    // ---------- Album ----------

    private fun albumScreen(root: LinearLayout, speak: Boolean) {
        val items = FamilyMail.items(this).sortedByDescending { it.time }
        root.addView(Ui.text(this, "📷 Od rodiny", 32f, bold = true, center = true))
        val newInThread = FamilyMail.threadUnseen(this).size
        root.addView(Ui.button(this, if (newInThread > 0) "💬  Celá rodina\n🔴 Nové vzkazy: $newInThread" else "💬  Celá rodina\nVzkazy pro všechny",
            if (newInThread > 0) Ui.ACCENT else Ui.CARD, if (newInThread > 0) android.graphics.Color.WHITE else Ui.ACCENT, sp = 24f) {
            speaker.stop(); nothingNew = false; threadOpen = true; render(speak = true, keep = false)
        }.apply { minHeight = dp(110) })
        if (nothingNew) {
            val card = Ui.card(this)
            card.addView(Ui.text(this, "Nic nového", 34f, bold = true, center = true))
            if (offline) card.addView(Ui.text(this, "Teď se nepodařilo spojit. Je telefon na internetu?", 20f, center = true, color = Ui.WARN))
            root.addView(card)
        }
        if (items.isEmpty()) {
            val line = "Zatím nic nepřišlo. Až vám rodina pošle fotku nebo vzkaz, ukáže se tady."
            root.addView(Ui.text(this, line, 22f, center = true))
            if (speak) speaker.say(if (nothingNew) "Nic nového. $line" else line)
        } else {
            root.addView(Ui.text(this, if (nothingNew) "Starší věci od rodiny. Ťukněte na to, co chcete vidět." else "Ťukněte na to, co chcete vidět.", 20f, center = true, color = Ui.MUTED))
            if (speak) speaker.say(if (nothingNew) "Nic nového. Starší věci od rodiny jsou tady." else "Všechno od rodiny. Ťukněte na to, co chcete vidět.")
            for (it in items) root.addView(row(it))
        }
        root.addView(Ui.button(this, "Zavřít", Ui.BG, Ui.MUTED, sp = 18f) { finish() })
    }

    private fun row(item: MailItem): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(if (item.seen) Ui.CARD else Ui.ACCENT_SOFT, 18, this@FamilyMailActivity, Ui.LINE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { nothingNew = false; currentId = item.id; album = false; render(speak = true) }
        }
        val thumb = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        if (item.isPhoto) {
            val f = FamilyMail.file(this, item.id)
            val b = try {
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 8 })
            } catch (e: Exception) { null }
            if (b != null) thumb.setImageBitmap(b)
            row.addView(thumb, LinearLayout.LayoutParams(dp(90), dp(90)).apply { marginEnd = dp(12) })
        } else {
            row.addView(Ui.text(this, when { item.isVoice -> "🎤"; item.isVideo -> "🎬"; else -> "✍️" }, 44f), LinearLayout.LayoutParams(dp(90), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) })
        }
        val label = (if (item.seen) "" else "🔴 Nové\n") + item.from + "\n" + day(item.time)
        row.addView(Ui.text(this, label, 20f, bold = !item.seen), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_ALBUM = "album"
        const val EXTRA_THREAD = "vlakno"
        /** Hotové odpovědi do vlákna rodiny: ikona, dvě mezery, text (odešle se jen text). */
        val QUICK = listOf("👍  Mám se dobře", "📞  Zavolejte mi", "🙏  Děkuju")
    }
}
