package cz.druhynazor

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Rádio přímo v Postaráno: jedno ťuknutí a hraje, nic se neinstaluje.
 *
 * Český rozhlas to dovoluje ve „Veřejných podmínkách redistribuce online obsahu“ (účinné od 1. 6. 2021,
 * informace.rozhlas.cz, ověřeno 28. 11. 2026): živé vysílání jen „na základě přímého odkazování na zdrojové
 * URL adresy streamů“, bez vlastního restreamingu, bez nahrávání a zpětného poslechu, bez úprav obsahu,
 * Český rozhlas uvést jako výrobce, aplikace se má serverům ČRo hlásit vlastním názvem (User-Agent).
 * To vše tady platí: hrajeme přímo z rozhlas.stream, nic neukládáme, na obrazovce je „Český rozhlas“.
 */
object Radio {
    const val ID = "ra"
    private const val PREFS = "radio"
    fun userAgent(ctx: Context): String {
        val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "?" }
        return "Postarano/$v (Android; aplikace pro seniory)"
    }

    data class Station(val id: String, val name: String, val about: String)

    /** Celostátní stanice (adresy podle rozhlas.stream, 128 kb/s MP3, záložně AAC). */
    val STATIONS = listOf(
        Station("dvojka", "Dvojka", "písničky a povídání"),
        Station("radiozurnal", "Radiožurnál", "zprávy a sport"),
        Station("pohoda", "Pohoda", "staré dobré písničky"),
        Station("vltava", "Vltava", "vážná hudba"),
        Station("plus", "Plus", "rozhovory"),
    )

    /** Hudební stanice na konci seznamu. */
    val MUSIC = listOf(
        Station("ddur", "D-dur", "vážná hudba bez povídání"),
        Station("jazz", "Jazz", "jazz a swing"),
    )

    /**
     * Krajské stanice ČRo (podmínky redistribuce platí pro všechny stanice ČRo). Seniorovi se ukáže jen
     * jedna, kterou rodina vybere v Nastavení. Id = název streamu na rozhlas.stream (ověřeno 5. 12. 2026).
     */
    val REGIONS = listOf(
        Station("radio_dab_praha", "Rozhlas Praha", "Praha"),
        Station("region", "Rozhlas Region", "Střední Čechy"),
        Station("ceske_budejovice", "Rozhlas České Budějovice", "Jižní Čechy"),
        Station("plzen", "Rozhlas Plzeň", "Plzeňský kraj"),
        Station("karlovy_vary", "Rozhlas Karlovy Vary", "Karlovarský kraj"),
        Station("sever", "Rozhlas Sever", "Ústecký kraj"),
        Station("liberec", "Rozhlas Liberec", "Liberecký kraj"),
        Station("hradec_kralove", "Rozhlas Hradec Králové", "Královéhradecký kraj"),
        Station("pardubice", "Rozhlas Pardubice", "Pardubický kraj"),
        Station("vysocina", "Rozhlas Vysočina", "Vysočina"),
        Station("brno", "Rozhlas Brno", "Jižní Morava"),
        Station("olomouc", "Rozhlas Olomouc", "Olomoucký kraj"),
        Station("zlin", "Rozhlas Zlín", "Zlínský kraj"),
        Station("ostrava", "Rozhlas Ostrava", "Moravskoslezský kraj"),
    )

    private val ALL = STATIONS + MUSIC + REGIONS
    fun byId(id: String?) = ALL.firstOrNull { it.id == id }

    private const val AUTO = "auto"
    private const val NONE = "zadny"
    private fun regionPref(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("kraj", AUTO) ?: AUTO

    /** Rodina nechala kraj na poloze telefonu (výchozí). */
    fun regionAuto(ctx: Context) = regionPref(ctx) == AUTO

    /**
     * Krajská stanice: ta, kterou rodina vybrala (senior může mít vztah ke kraji, kde dřív žil),
     * jinak odhad podle místa z Počasí nebo poslední známé polohy telefonu. Počítá se jen v telefonu, nic se neposílá.
     */
    fun region(ctx: Context): Station? = when (val id = regionPref(ctx)) {
        NONE -> null
        AUTO -> Weather.place(ctx)?.let { (lat, lon) -> guessRegion(lat, lon) }
        else -> REGIONS.firstOrNull { it.id == id }
    }

    /** null = podle polohy telefonu, jinak vybraná stanice. setNoRegion = žádná. */
    fun setRegion(ctx: Context, s: Station?) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("kraj", s?.id ?: AUTO).apply()
    fun setNoRegion(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("kraj", NONE).apply()

    /** Nejbližší z několika měst každého kraje. Přibližné, na hranicích krajů se může splést (proto jde kraj změnit). */
    private val TOWNS = listOf(
        Triple("radio_dab_praha", 50.08, 14.43),
        Triple("region", 50.15, 14.10), Triple("region", 49.78, 14.69), Triple("region", 50.41, 14.90),
        Triple("region", 50.03, 15.20), Triple("region", 49.69, 14.01), Triple("region", 50.10, 13.73),
        Triple("region", 50.35, 14.47), Triple("region", 49.95, 15.27),
        Triple("ceske_budejovice", 48.97, 14.47), Triple("ceske_budejovice", 49.41, 14.68), Triple("ceske_budejovice", 49.31, 14.15),
        Triple("ceske_budejovice", 48.81, 14.32),
        Triple("plzen", 49.75, 13.38), Triple("plzen", 49.40, 13.29), Triple("plzen", 49.44, 12.93),
        Triple("karlovy_vary", 50.23, 12.87), Triple("karlovy_vary", 50.08, 12.37), Triple("karlovy_vary", 50.18, 12.64),
        Triple("sever", 50.66, 14.03), Triple("sever", 50.46, 13.42), Triple("sever", 50.64, 13.82), Triple("sever", 50.78, 14.21),
        Triple("sever", 50.36, 13.80),
        Triple("liberec", 50.77, 15.06), Triple("liberec", 50.69, 14.54), Triple("liberec", 50.59, 15.16),
        Triple("hradec_kralove", 50.21, 15.83), Triple("hradec_kralove", 50.56, 15.91), Triple("hradec_kralove", 50.41, 16.16),
        Triple("hradec_kralove", 50.43, 15.35),
        Triple("pardubice", 50.04, 15.78), Triple("pardubice", 49.95, 16.16), Triple("pardubice", 49.76, 16.47),
        Triple("pardubice", 49.95, 15.79),
        Triple("vysocina", 49.40, 15.59), Triple("vysocina", 49.61, 15.58), Triple("vysocina", 49.56, 16.08),
        Triple("vysocina", 49.21, 15.88), Triple("vysocina", 49.42, 15.21),
        Triple("brno", 49.20, 16.61), Triple("brno", 48.86, 16.05), Triple("brno", 48.76, 16.88), Triple("brno", 48.85, 17.13),
        Triple("brno", 49.48, 16.66),
        Triple("olomouc", 49.59, 17.25), Triple("olomouc", 49.47, 17.11), Triple("olomouc", 49.46, 17.45),
        Triple("olomouc", 49.97, 16.97), Triple("olomouc", 50.23, 17.20),
        Triple("zlin", 49.23, 17.67), Triple("zlin", 49.07, 17.46), Triple("zlin", 49.47, 17.97), Triple("zlin", 49.30, 17.39),
        Triple("ostrava", 49.83, 18.28), Triple("ostrava", 49.94, 17.90), Triple("ostrava", 49.68, 18.35),
        Triple("ostrava", 49.75, 18.62), Triple("ostrava", 49.59, 17.99), Triple("ostrava", 50.08, 17.70),
    )

    fun guessRegion(lat: Double, lon: Double): Station? {
        // Mimo Česko nehádat
        if (lat !in 48.5..51.1 || lon !in 12.0..18.9) return null
        val k = Math.cos(Math.toRadians(lat))
        // Praha je malá a obklopená Středočeským krajem: jen do ~12 km od centra
        val dPraha = Math.hypot(lat - 50.08, (lon - 14.43) * k) * 111
        if (dPraha < 12) return REGIONS.first { it.id == "radio_dab_praha" }
        val best = TOWNS.filter { it.first != "radio_dab_praha" }
            .minByOrNull { (_, la, lo) -> Math.hypot(lat - la, (lon - lo) * k) } ?: return null
        return REGIONS.firstOrNull { it.id == best.first }
    }

    /** Co uvidí senior: celostátní, pak jeho kraj, pak hudební. */
    fun shown(ctx: Context): List<Station> = STATIONS + listOfNotNull(region(ctx)) + MUSIC

    fun urls(s: Station) = listOf(
        "https://rozhlas.stream/${s.id}.mp3",
        "https://rozhlas.stream/${s.id}_high.aac",
        "https://rozhlas.stream/${s.id}_mp3_128.mp3",
    ).distinct()

    fun enabled(ctx: Context) = Care.enabled(ctx, ID)

    fun last(ctx: Context): Station {
        val id = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("stanice", "dvojka")
        return shown(ctx).firstOrNull { it.id == id } ?: STATIONS.first()
    }

    private fun setLast(ctx: Context, s: Station) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("stanice", s.id).apply()

    // ---------- Stav přehrávání (čte obrazovka) ----------

    enum class State { OFF, LOADING, PLAYING, ERROR }
    @Volatile var state = State.OFF; private set
    @Volatile var current: Station? = null; private set
    var listener: (() -> Unit)? = null

    internal fun set(st: State, s: Station? = current) {
        state = st; current = s
        Handler(Looper.getMainLooper()).post { listener?.invoke() }
    }

    val playing get() = state == State.PLAYING || state == State.LOADING

    fun play(ctx: Context, s: Station) {
        setLast(ctx, s)
        set(State.LOADING, s)
        val i = Intent(ctx, RadioService::class.java).setAction(RadioService.PLAY).putExtra("id", s.id)
        ctx.startForegroundService(i)
    }

    fun stop(ctx: Context) {
        if (state == State.OFF) return
        ctx.startService(Intent(ctx, RadioService::class.java).setAction(RadioService.STOP))
    }

    /** Dlaždice na úvodní obrazovce: otevře rádio a rovnou pustí naposledy poslouchanou stanici. */
    fun open(a: Activity) {
        a.startActivity(Intent(a, RadioActivity::class.java).putExtra(RadioActivity.EXTRA_AUTOPLAY, true))
    }
}

/** Hraje i se zhasnutým displejem. Při telefonátu ztichne a pak pokračuje. */
class RadioService : Service() {

    private var player: MediaPlayer? = null
    private var station: Radio.Station? = null
    private var urlIndex = 0
    private lateinit var audio: AudioManager
    private var focus: AudioFocusRequest? = null
    private var pausedByCall = false
    // Ztlumit: rádio hraje dál potichu, po zapnutí zvuku je zase slyšet
    private val muteListener = Mute.listen { muted -> val v = if (muted) 0f else 1f; try { player?.setVolume(v, v) } catch (_: Exception) { } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PLAY -> {
                val s = Radio.byId(intent.getStringExtra("id")) ?: Radio.STATIONS.first()
                foreground(s)
                start(s)
            }
            STOP -> stopAll()
            else -> stopAll()
        }
        return START_NOT_STICKY
    }

    private fun foreground(s: Radio.Station) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Rádio", NotificationManager.IMPORTANCE_LOW))
        val tap = Notify.tapIntent(this, Intent(this, RadioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), 6262)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("📻 Hraje rádio: ${s.name}")
            .setContentText("Český rozhlas. Ťukněte sem, když ho chcete vypnout.")
            .setContentIntent(tap)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTIF, n)
        } catch (e: Exception) {
            Log.w("DruhyNazor", "Rádio: nejde spustit", e)
        }
    }

    private fun start(s: Radio.Station) {
        release()
        station = s
        urlIndex = 0
        if (!takeFocus()) { Radio.set(Radio.State.ERROR, s); stopAll(keepState = true); return }
        open()
    }

    private fun open() {
        val s = station ?: return
        val list = Radio.urls(s)
        if (urlIndex >= list.size) { Radio.set(Radio.State.ERROR, s); stopAll(keepState = true); return }
        val url = list[urlIndex]
        Radio.set(Radio.State.LOADING, s)
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            mp.setDataSource(this, Uri.parse(url), mapOf("User-Agent" to Radio.userAgent(this)))
            mp.setOnPreparedListener { if (player === it) { if (Mute.on(this, important = false)) it.setVolume(0f, 0f); it.start(); Radio.set(Radio.State.PLAYING, s) } }
            mp.setOnErrorListener { p, what, extra ->
                Log.w("DruhyNazor", "Rádio: $url nejde ($what/$extra)")
                if (player === p) { p.release(); player = null; urlIndex++; open() }
                true
            }
            mp.setOnCompletionListener { p -> if (player === p) { p.release(); player = null; open() } }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w("DruhyNazor", "Rádio: $url", e)
            mp.release(); player = null; urlIndex++; open()
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> stopAll()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                player?.let { if (it.isPlaying) { it.pause(); pausedByCall = true } }
            AudioManager.AUDIOFOCUS_GAIN -> if (pausedByCall) {
                pausedByCall = false
                // Živé vysílání po pauze raději načíst znovu, ať nehraje zpožděně
                station?.let { urlIndex = 0; release(); open() }
            }
        }
    }

    private fun takeFocus(): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focus = req
        return audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun release() {
        player?.let { try { it.release() } catch (_: Exception) { } }
        player = null
    }

    private fun stopAll(keepState: Boolean = false) {
        release()
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        if (!keepState) Radio.set(Radio.State.OFF, null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        release()
        focus?.let { audio.abandonAudioFocusRequest(it) }
        if (Radio.state != Radio.State.ERROR) Radio.set(Radio.State.OFF, null)
        super.onDestroy()
    }

    companion object {
        const val PLAY = "hrat"
        const val STOP = "vypnout"
        private const val CHANNEL = "radio"
        private const val NOTIF = 62
    }
}
