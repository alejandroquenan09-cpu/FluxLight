package com.luces.musica

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.media.*
import android.media.projection.*
import android.media.session.*
import android.os.*
import android.service.notification.NotificationListenerService
import androidx.palette.graphics.Palette
import kotlin.math.*

class NotifListener : NotificationListenerService()

@SuppressLint("MissingPermission")
class LightService : Service() {
    companion object {
        @Volatile var status = "Detenido"; @Volatile var color = Color.BLACK; @Volatile var mode = "off"
        @Volatile var song = Color.rgb(255, 80, 0); @Volatile var title = ""; @Volatile var artist = ""; @Volatile var art: Bitmap? = null
        @Volatile var bpm = 0; @Volatile var bassLvl = 0f; @Volatile var pulseLvl = 0f
        @Volatile var mOn = true; @Volatile var mHue = 280f; @Volatile var mSat = 100; @Volatile var mBri = 100; @Volatile var mFx = 0; @Volatile var mSpeed = 50
        @Volatile var style = 1; @Volatile var useArt = true; @Volatile var mfx = 0
        @Volatile var musicMid = 70; @Volatile var musicHigh = 35
        @Volatile var pal = intArrayOf(Color.rgb(255, 80, 0))
        @Volatile var autoFx = false; @Volatile var drops = true; @Volatile var sleepAt = 0L
        @Volatile var testAt = 0L; @Volatile var dropAt = 0L; @Volatile var inst: LightService? = null
        @Volatile var playing = false; @Volatile var durMs = 0L; @Volatile var posBase = 0L; @Volatile var posTime = 0L
        @Volatile var buildUp = false; @Volatile var recBuf: StringBuilder? = null; @Volatile var recUntil = 0L
        val bands = FloatArray(16)
        @Volatile var gR = 100; @Volatile var gG = 100; @Volatile var gB = 100; @Volatile var order = 0; @Volatile var gamma10 = 14
    }

    @Volatile private var running = false
    @Volatile private var ready = false
    private val h = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var chr: BluetoothGattCharacteristic? = null
    private var proj: MediaProjection? = null
    private var th: Thread? = null
    private var ctrl: MediaController? = null
    private var lastKey = ""
    private var fromArt = false
    private var lastSend = 0L
    private val seen = LinkedHashSet<String>()
    private val pre = listOf("ELK", "LED", "BLE", "MELK", "LOTUS", "TRIONES", "QHM")

    override fun onCreate() { super.onCreate(); inst = this }

    override fun onBind(i: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null || i.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        val music = i.action != "MANUAL"
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("l", "Luces", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, LightService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "l").setContentTitle("Luces conectadas").setSmallIcon(android.R.drawable.ic_media_play)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Detener", stop).build()).build()
        startForeground(1, n, if (music) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        mode = "switching"; th?.join(500)
        proj?.stop(); proj = null
        if (music) {
            proj = getSystemService(MediaProjectionManager::class.java).getMediaProjection(i.getIntExtra("code", 0), i.getParcelableExtra<Intent>("data")!!)
            proj!!.registerCallback(object : MediaProjection.Callback() {}, h)
        }
        if (!running) { running = true; status = "Buscando luces…"; scan(); h.post(poll) }
        mode = if (music) "music" else "manual"
        th = Thread { if (music) loop() else manual() }.also { it.start() }
        return START_NOT_STICKY
    }

    // ---------- Bluetooth (Lotus Lantern / ELK-BLEDOM) ----------
    private fun scanner() = getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner

    private fun scan() {
        val sc = scanner()
        if (sc == null) { status = "Enciende el Bluetooth"; h.postDelayed({ if (running && !ready) scan() }, 3000); return }
        sc.startScan(scanCb)
    }

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(t: Int, r: ScanResult) {
            val n = r.scanRecord?.deviceName ?: return
            if (pre.any { n.uppercase().startsWith(it) }) {
                scanner()?.stopScan(this)
                status = "Conectando a $n…"
                gatt = r.device.connectGatt(this@LightService, false, gcb, BluetoothDevice.TRANSPORT_LE)
            } else { seen.add(n); status = "Buscando luces… vi: " + seen.take(5).joinToString() }
        }
    }

    private val gcb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, s: Int, ns: Int) {
            if (ns == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
            else { ready = false; g.close(); gatt = null; if (running) { status = "Reconectando…"; h.postDelayed({ if (running) scan() }, 2000) } }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, s: Int) {
            chr = g.services.flatMap { it.characteristics }.firstOrNull {
                val u = it.uuid.toString(); u.startsWith("0000fff3") || u.startsWith("0000ffe9") || u.startsWith("0000ffe1")
            }
            if (chr == null) { status = "Estas luces no tienen un canal compatible"; return }
            ready = true; status = "Luces conectadas ✔"
            write(cmd(0, 4, 0xF0, 0, 1, 0xFF))
        }
    }

    private fun cmd(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) =
        byteArrayOf(0x7E, a.toByte(), b.toByte(), c.toByte(), d.toByte(), e.toByte(), f.toByte(), 0, 0xEF.toByte())

    @Suppress("DEPRECATION")
    private fun write(b: ByteArray) {
        val c = chr ?: return
        if (!ready) return
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        c.value = b
        gatt?.writeCharacteristic(c)
    }

    // Aplica balance de color, contraste (gamma) y orden de canales de la cinta
    private fun out(c0: Int, b0: Float) {
        var c = c0; var b = b0
        val ta = SystemClock.elapsedRealtime() - testAt
        if (testAt > 0 && ta in 0..2400) { c = intArrayOf(Color.RED, Color.GREEN, Color.BLUE)[(ta / 800).toInt().coerceIn(0, 2)]; b = 1f }
        val gm = gamma10 / 10f
        fun ch(v: Int, gain: Int) = (255f * (v / 255f * b).coerceIn(0f, 1f).pow(gm) * gain / 100f).toInt().coerceIn(0, 255)
        val r = ch(Color.red(c), gR); val g = ch(Color.green(c), gG); val bl = ch(Color.blue(c), gB)
        color = Color.rgb(r, g, bl)
        val o = when (order) { 1 -> intArrayOf(r, bl, g); 2 -> intArrayOf(g, r, bl); 3 -> intArrayOf(g, bl, r); 4 -> intArrayOf(bl, r, g); 5 -> intArrayOf(bl, g, r); else -> intArrayOf(r, g, bl) }
        write(cmd(0, 5, 3, o[0], o[1], o[2]))
    }

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

    // ---------- Color y datos de la canción ----------
    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            if (sleepAt > 0 && SystemClock.elapsedRealtime() > sleepAt) { sleepAt = 0; stopSelf(); return }
            try { checkMedia() } catch (e: Exception) { if (!ready) status = "Activa el acceso a notificaciones para Luces" }
            h.postDelayed(this, 1000)
        }
    }

    private fun checkMedia() {
        val l = getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(this, NotifListener::class.java))
        val c = l.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: l.firstOrNull() ?: return
        val m = c.metadata ?: return
        ctrl = c
        playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
        posBase = c.playbackState?.position ?: 0L; posTime = c.playbackState?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime()
        durMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val t = m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val a = m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val key = "$t|$a"
        if (key == lastKey && (fromArt || bmp == null)) return
        lastKey = key; fromArt = bmp != null
        title = t; artist = a; art = bmp
        song = if (bmp != null) fromBitmap(bmp) else Color.HSVToColor(floatArrayOf(abs(key.hashCode()) % 360f, 1f, 1f))
        if (bmp == null) pal = intArrayOf(song, Color.HSVToColor(floatArrayOf((abs(key.hashCode()) % 360f + 40f) % 360f, 1f, 1f)), Color.HSVToColor(floatArrayOf((abs(key.hashCode()) % 360f + 200f) % 360f, 1f, 1f)))
    }

    private fun boost(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        if (hsv[1] >= 0.15f) hsv[1] = max(hsv[1], 0.75f)
        hsv[2] = 1f
        return Color.HSVToColor(hsv)
    }

    private fun fromBitmap(b: Bitmap): Int {
        val p = Palette.from(Bitmap.createScaledBitmap(b, 96, 96, true)).maximumColorCount(16).generate()
        val ok = p.swatches.filter { it.hsl[2] in 0.2f..0.85f }
        val sw = ok.maxByOrNull { it.population * (0.3f + it.hsl[1]) } ?: p.dominantSwatch
        val main = boost(sw?.rgb ?: Color.rgb(255, 80, 0))
        pal = ok.filter { it.hsl[1] > 0.25f }.sortedByDescending { it.population }.take(4).map { boost(it.rgb) }.toIntArray().let { if (it.isEmpty()) intArrayOf(main) else it }
        if (pal.size < 3) { val hs = FloatArray(3); Color.colorToHSV(main, hs); pal = (pal.toList() + listOf(30f, -35f, 180f).map { Color.HSVToColor(floatArrayOf((hs[0] + it + 360f) % 360f, max(hs[1], 0.7f), 1f)) }).take(4).toIntArray() }
        return main
    }

    fun transport(k: Int) {
        val t = ctrl?.transportControls ?: return
        when (k) { 0 -> t.skipToPrevious(); 1 -> if (playing) t.pause() else t.play(); else -> t.skipToNext() }
    }

    // ---------- Modo manual: color, brillo y efectos ----------
    private fun manual() {
        var t = 0f; var step = -1; var rh = 0f; var fl = 1f
        val rnd = java.util.Random()
        while (running && mode == "manual") {
            t += 0.05f * (0.2f + mSpeed / 50f)
            var hue = mHue; var b = mBri / 100f; var sat = mSat / 100f
            when (mFx) {
                1 -> b *= 0.5f + 0.5f * sin(t * 2f)
                2 -> b *= if ((t * 2).toInt() % 2 == 0) 1f else 0f
                3 -> hue = (t * 40f) % 360f
                4 -> b *= exp(-(t % 1.5f) * 4f)
                5 -> { if (t.toInt() != step) { step = t.toInt(); rh = rnd.nextFloat() * 360f }; hue = rh }
                6 -> { hue = 10f + rnd.nextFloat() * 30f; sat = 1f; fl += 0.4f * (rnd.nextFloat() - fl); b *= 0.35f + 0.65f * fl }
                7 -> { hue = if ((t * 3).toInt() % 2 == 0) 0f else 230f; sat = 1f; b *= if ((t * 12).toInt() % 3 == 0) 0f else 1f }
                8 -> { sat = 0.15f; fl *= 0.82f; if (rnd.nextFloat() < 0.04f) fl = 1f; b *= fl }
                9 -> { hue = 120f + 160f * (0.5f + 0.5f * sin(t * 0.5f)); b *= 0.5f + 0.5f * sin(t * 0.9f + 1f) }
                10 -> hue = mHue + 45f * sin(t)
            }
            if (!mOn) b = 0f
            out(Color.HSVToColor(floatArrayOf(((hue % 360f) + 360f) % 360f, sat.coerceIn(0f, 1f), 1f)), b.coerceIn(0f, 1f))
            Thread.sleep(45)
        }
    }

    // ---------- Modo música ----------
    // Validado en simulación (EDM, reggaetón, trap, drum&bass, baladas, K-pop con subida y coro).
    // Golpes: bombo/bajo -> ataque en escala log -> umbral adaptativo.
    // Drops (3 señales): A) vuelve el bajo tras un corte; B) termina una subida (riser de agudos) y entra un golpe fuerte;
    // C) salto brusco del bajo respecto a los últimos segundos.
    private fun loop() {
        try {
            val sr = 44100
            val cfg = AudioPlaybackCaptureConfiguration.Builder(proj!!).addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).build()
            val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
            val rec = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(16384).setAudioPlaybackCaptureConfig(cfg).build()
            rec.startRecording()
            val pr = getSharedPreferences("p", 0)
            val buf = ShortArray(1024)
            val dt = 512f / sr
            val t0 = SystemClock.elapsedRealtime()
            val hist = FloatArray(86); var hi = 0
            val bins = FloatArray(40)
            fun addIv(ms: Float) {
                val i = ((ms - 300f) / 20f).toInt()
                if (i in bins.indices) { bins[i] += 1f; if (i > 0) bins[i - 1] += 0.5f; if (i < bins.size - 1) bins[i + 1] += 0.5f }
            }
            val cut = floatArrayOf(50f, 80f, 120f, 180f, 260f, 380f, 550f, 800f, 1200f, 1800f, 2700f, 4000f, 6000f, 9000f, 13000f)
            val ca = FloatArray(15) { (2.0 * PI * cut[it] / sr).toFloat().coerceAtMost(0.95f) }
            val lp = FloatArray(15); val be = FloatArray(16); val bp = FloatArray(16) { 0.001f }
            var l1 = 0f; var l2 = 0f; var lv1 = 0f; var lv2 = 0f; var peakOs = 0.3f; var pv = 0.01f
            var vSm = 0f; var vAvg = 0f; var vol = 0f; var pulse = 0f; var quiet = 0; var zero = 0; var cen = 0f
            var hF = 0f; var hM = 0f; var hS = 0f; var rF = 0f; var rS = 0f; var vF = 0f; var vS = 0f
            var rise = 0f; var build = false; var hPeak = 0f; var buildAt = 0L; var armed = -1L; var bphase = 0f
            var lastBeat = 0L; var lastStrong = 0L; var grid = 0L; var period = 0f; var lastS = 0f
            var calmStart = -1L; var lcLen = 0L; var lcStart = -1L; var lcEnd = 0L
            val strong = ArrayList<Long>()
            var beats = 0; var barAt = 0L; var barIdx = 0; var hueAcc = 0f; var fire = 1f
            var spark = 0f; var sparkC = song; var flash = 0f; var echoAt = 0L
            var dropAt0 = 0L; var lastDrop = 0L; var dropN = 0; var fxAt = SystemClock.elapsedRealtime()
            fun startDrop(now: Long) { dropAt0 = now; lastDrop = now; dropAt = now; armed = -1L; dropN++; barIdx++; barAt = now; build = false; rise = 0f }
            while (running && mode == "music") {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                val fr = n / 2
                var eb = 0f; var er = 0f; var eh = 0f
                java.util.Arrays.fill(be, 0f)
                for (k in 0 until fr) {
                    val x = (buf[2 * k] + buf[2 * k + 1]) / 65536f
                    l1 += 0.0143f * (x - l1); l2 += 0.0143f * (l1 - l2)
                    eb += l2 * l2; er += x * x
                    var prev = 0f
                    for (i in 0 until 15) { lp[i] += ca[i] * (x - lp[i]); val dd = lp[i] - prev; be[i] += dd * dd; prev = lp[i] }
                    val d2 = x - prev; be[15] += d2 * d2
                    val hh = x - lp[10]; eh += hh * hh
                }
                val v = sqrt(eb / fr); val rms = sqrt(er / fr); val hv = sqrt(eh / fr)
                val now = SystemClock.elapsedRealtime()
                val warm = now - t0 > 8000
                // espectro en vivo (16 bandas) y centroide
                var sumE = 0f; var sumK = 0f
                for (i in 0 until 16) {
                    val lvl = sqrt(be[i] / fr)
                    bp[i] = max(lvl, bp[i] * 0.9995f).coerceAtLeast(0.0008f)
                    val tg = (lvl / bp[i]).coerceIn(0f, 1f)
                    bands[i] += (tg - bands[i]) * (if (tg > bands[i]) 0.6f else 0.15f)
                    sumE += lvl; sumK += lvl * i
                }
                if (sumE > 1e-5f) cen += 0.1f * (sumK / sumE - cen)
                zero = if (er == 0f) zero + 1 else 0
                if (zero > 340 && playing) status = "No recibo audio de la app que suena (puede bloquear la captura)"
                else if (zero == 0 && status.startsWith("No recibo")) status = "Luces conectadas ✔"
                quiet = if (rms < 0.003f) quiet + 1 else 0
                // ataque de bajos en escala logarítmica + umbral adaptativo
                val lv = ln(1f + 80f * v)
                val os = max(0f, lv - min(lv1, lv2)); lv2 = lv1; lv1 = lv
                hist[hi] = os; hi = (hi + 1) % hist.size
                var mean = 0f; for (q in hist) mean += q
                mean /= hist.size
                var sd = 0f; for (q in hist) sd += (q - mean) * (q - mean)
                sd = sqrt(sd / hist.size)
                peakOs = max(os, peakOs * 0.9995f).coerceAtLeast(0.3f)
                pv = max(v, pv * 0.9993f).coerceAtLeast(0.004f)
                vSm += 0.12f * (v - vSm); vAvg += 0.0012f * (v - vAvg)
                hF += 0.05f * (hv - hF); hM += 0.02f * (hv - hM); hS += 0.004f * (hv - hS)
                rF += 0.05f * (rms - rF); rS += 0.004f * (rms - rS); vF += 0.05f * (v - vF); vS += 0.004f * (v - vS)
                if (vSm < 0.3f * vAvg) { if (calmStart < 0) calmStart = now }
                else if (vSm > 0.5f * vAvg) { if (calmStart > 0) { lcLen = now - calmStart; lcEnd = now; lcStart = calmStart }; calmStart = -1L }
                // subida (riser): agudos que crecen de forma sostenida
                if (hM > 1.35f * hS && hS > 0.002f && warm) rise += dt else rise = max(0f, rise - 2f * dt)
                if (!build && rise >= 1.2f) { build = true; hPeak = hM; buildAt = now }
                if (build) {
                    hPeak = max(hPeak, hM)
                    if ((hF < 0.55f * hPeak && hM < 0.85f * hPeak) || now - buildAt > 14000) {
                        val fresh = now - buildAt <= 14000
                        build = false; rise = 0f
                        if (fresh) armed = now + 700
                        if (drops && fresh && vF > 1.4f * vS && rS > 0.01f && now - lastDrop > 8000) startDrop(now)
                    }
                }
                buildUp = build && drops
                val prec = pr.getInt("prec", 60) / 100f
                val thr = max(mean + (1f + 1.6f * prec) * sd, 0.22f)
                var beat = false
                if (os > thr && os > 0.25f * peakOs && v > 0.0015f && now - lastBeat > max(200f, 0.4f * period)) {
                    var s = (os / peakOs).coerceIn(0.4f, 1f)
                    if (period > 0f && grid > 0L) {
                        val ph = (now - grid) / period; val f2 = ph - floor(ph)
                        if (min(f2, 1f - f2) > 0.22f) s *= 0.6f else grid = now
                    } else if (grid == 0L) grid = now
                    if (s > 0.45f) {
                        if (lastStrong > 0) {
                            for (i in bins.indices) bins[i] *= 0.985f
                            val iv = (now - lastStrong).toFloat()
                            addIv(iv); if (iv > 600f) addIv(iv / 2f)
                            var bi = 0; for (i in bins.indices) if (bins[i] > bins[bi]) bi = i
                            period = if (bins[bi] > 3f) 310f + 20f * bi else 0f
                        }
                        lastStrong = now; strong.add(now); if (strong.size > 80) strong.removeAt(0)
                    }
                    var cs = -1L; var cl = 0L
                    if (calmStart > 0) { cs = calmStart; cl = now - calmStart } else if (now - lcEnd < 300) { cs = lcStart; cl = lcLen }
                    var ok = false
                    if (s >= 0.6f && cl >= 1500 && cs > 0 && strong.count { it > cs - 12000 && it <= cs } >= 8) ok = true
                    if (s >= 0.6f && now < armed) ok = true
                    if (s >= 0.7f && vS > 0.004f && vF > 1.6f * vS && warm) ok = true
                    if (drops && ok && now - lastDrop > 8000) startDrop(now)
                    pulse = max(pulse, s); lastS = s; lastBeat = now; beats++; hueAcc = (hueAcc + 28f) % 360f; beat = true
                }
                if (lastBeat > 0 && now - lastBeat > 6000) { bins.fill(0f); period = 0f; grid = 0L; lastStrong = 0L }
                // registro de diagnóstico (se puede compartir desde Ajustes)
                val rbuf = recBuf
                if (rbuf != null && now < recUntil) {
                    rbuf.append(now - t0).append(',').append((v * 1e5f).toInt()).append(',').append((rms * 1e5f).toInt()).append(',').append((hv * 1e5f).toInt())
                    for (i in 0 until 16) rbuf.append(',').append((sqrt(be[i] / fr) * 1e5f).toInt())
                    rbuf.append(if (beat) ",1" else ",0").append(if (dropAt0 == now) ",1\n" else ",0\n")
                }
                pulse *= exp(-dt / ((if (period > 0f) period * 0.33f else 260f).coerceIn(110f, 420f) / 1000f))
                if (mfx == 10) { if (beat && lastS >= 0.6f) echoAt = now + 150; if (echoAt > 0 && now >= echoAt) { pulse = max(pulse, 0.6f); echoAt = 0L } }
                pulseLvl = pulse; bassLvl = (v / pv).coerceIn(0f, 1f)
                bpm = if (period > 0f && now - lastBeat < 3000) (60000f / period).toInt() else 0
                vol += 0.012f * (rms * 4f - vol)
                if (autoFx && now - fxAt > 20000) { mfx = if (mfx >= 11) 1 else mfx + 1; fxAt = now }
                val barMs = if (period > 0f) period * 4f else 2400f
                if ((lastStrong == now && now - barAt >= barMs * 0.9f) || now - barAt > barMs * 1.6f) { barAt = now; barIdx++ }
                val level = 0.35f + 0.65f * vol.coerceIn(0f, 1f)
                val fl = floatArrayOf(0.25f, 0.1f, 0f)[style.coerceIn(0, 2)]
                val rb = if (period > 0f && grid > 0L) 0.5f + 0.5f * cos(2f * PI.toFloat() * ((now - grid) / period)) else pulse
                val hiL = ((bands[12] + bands[13] + bands[14] + bands[15]) / 4f).coerceIn(0f, 1f)
                val loL = ((bands[0] + bands[1] + bands[2] + bands[3]) / 4f).coerceIn(0f, 1f)
                val mdL = ((bands[4] + bands[5] + bands[6] + bands[7] + bands[8] + bands[9] + bands[10]) / 7f).coerceIn(0f, 1f)
                var b = if (quiet > 80) 0f else level * (fl + (1f - fl) * pulse)
                val p = pal
                var c = if (useArt) song else Color.HSVToColor(floatArrayOf(mHue, mSat / 100f, 1f))
                when (mfx) {
                    0 -> { c = if (useArt) p[barIdx % p.size] else Color.HSVToColor(floatArrayOf((mHue + 47f * barIdx) % 360f, mSat / 100f, 1f)); c = mix(c, Color.WHITE, 0.45f * hiL * hiL) }
                    2 -> if (useArt) c = p[beats % p.size]
                    3 -> c = Color.HSVToColor(floatArrayOf(hueAcc, 1f, 1f))
                    4 -> { fire += 0.5f * (kotlin.random.Random.nextFloat() - fire); c = Color.HSVToColor(floatArrayOf(8f + 30f * (1f - pulse), 1f, 1f)); b *= 0.6f + 0.4f * fire }
                    5 -> { b = if (quiet > 80) 0f else level * pulse * pulse; c = Color.rgb((Color.red(c) + 510) / 3, (Color.green(c) + 510) / 3, (Color.blue(c) + 510) / 3) }
                    6 -> if (quiet <= 80) b = level * (0.12f + 0.88f * rb)
                    7 -> if (useArt && p.size > 1) c = mix(p[beats % p.size], p[(beats + 1) % p.size], 1f - pulse)
                    8 -> c = Color.HSVToColor(floatArrayOf((cen / 15f * 270f).coerceIn(0f, 270f), 1f, 1f))
                    9 -> {
                        val mx = max(max(loL, mdL), hiL).coerceAtLeast(0.05f)
                        c = Color.rgb((255 * loL / mx).toInt().coerceIn(0, 255), (255 * mdL / mx).toInt().coerceIn(0, 255), (255 * hiL / mx).toInt().coerceIn(0, 255))
                        b = if (quiet > 80) 0f else level * (0.15f + 0.85f * max(pulse, (loL + mdL + hiL) / 3f))
                    }
                    11 -> {
                        if (kotlin.random.Random.nextFloat() < 0.3f * hiL * hiL) { spark = 1f; sparkC = p[rnd0(p.size)] }
                        spark *= exp(-dt / 0.06f); c = sparkC
                        b = if (quiet > 80) 0f else level * (0.05f + 0.95f * max(spark, pulse * 0.4f))
                    }
                    12 -> { b = if (quiet <= 80 && now - lastBeat < 70) 1f else 0f; if (pulse > 0.85f) c = Color.WHITE }
                    13 -> {
                        // Pulso/transitorios + energía sostenida de medios y agudos.
                        // Los medios son un indicador aproximado de voz/instrumentos, no separación de fuentes.
                        val midResponse = (mdL * musicMid / 100f).coerceIn(0f, 1f)
                        val highResponse = (hiL * musicHigh / 100f).coerceIn(0f, 1f)
                        val ambience = (0.55f * midResponse + 0.25f * highResponse).coerceIn(0f, 1f)
                        c = mix(p[beats % p.size], Color.WHITE, (0.08f + 0.28f * highResponse).coerceIn(0f, 0.36f))
                        b = if (quiet > 80) 0f else level * (0.12f + 0.62f * pulse + 0.26f * ambience).coerceIn(0f, 1f)
                    }
                }
                // subida: crescendo con parpadeo cada vez más rápido y color que se blanquea
                if (build && drops) {
                    val k = ((now - buildAt) / 6000f).coerceIn(0f, 1f)
                    bphase += dt * (2f + 14f * k)
                    val flick = 0.5f + 0.5f * sin(2f * PI.toFloat() * bphase)
                    c = mix(c, Color.WHITE, 0.6f * k * k)
                    b = max(level * (0.2f + 0.5f * k) * (0.5f + 0.5f * flick), pulse * level * 0.8f)
                } else if (drops && calmStart > 0 && lastStrong > 0 && now - calmStart in 700..6000) {
                    val k = ((now - calmStart - 700) / 5300f).coerceIn(0f, 1f)
                    b = level * (0.1f + 0.5f * k) * (0.5f + 0.5f * sin(now / 1000f * 2f * PI.toFloat() * (1f + 3f * k)))
                }
                // show del drop (cambia en cada drop): estrobo+explosión, apagón+flashes, rayos, ola arcoíris
                val d0 = now - dropAt0
                if (dropAt0 > 0 && d0 < 3600) {
                    when (dropN % 4) {
                        0 -> if (d0 < 700) { c = Color.WHITE; b = if ((now / 55) % 2 == 0L) 1f else 0f } else { c = Color.HSVToColor(floatArrayOf((now * 0.54f) % 360f, 1f, 1f)); b = 0.55f + 0.45f * pulse }
                        1 -> if (d0 < 150) { c = Color.WHITE; b = 1f } else if (d0 < 400) { b = 0f } else { c = p[beats % p.size]; b = 0.3f + 0.7f * pulse }
                        2 -> { if (kotlin.random.Random.nextFloat() < 0.14f) flash = 1f; flash *= exp(-dt / 0.08f); c = mix(Color.rgb(20, 40, 255), Color.WHITE, flash); b = 0.12f + 0.88f * flash }
                        else -> if (d0 < 1200) { c = Color.HSVToColor(floatArrayOf((d0 * 0.72f) % 360f, 1f, 1f)); b = 1f } else { c = p[beats % p.size]; b = 0.4f + 0.6f * pulse }
                    }
                }
                b = (b * pr.getInt("sens", 100) / 100f).coerceIn(0f, 1f)
                if (now - lastSend >= (if (beat) 20 else 45)) { lastSend = now; out(c, b) }
            }
            rec.stop(); rec.release()
        } catch (e: Exception) { status = "Error de audio: " + e.message }
        bassLvl = 0f; bpm = 0; pulseLvl = 0f; buildUp = false; java.util.Arrays.fill(bands, 0f)
    }

    private fun rnd0(n: Int) = (kotlin.random.Random.nextFloat() * n).toInt().coerceIn(0, n - 1)

    override fun onDestroy() {
        running = false; mode = "off"; inst = null
        h.removeCallbacksAndMessages(null)
        try { scanner()?.stopScan(scanCb) } catch (e: Exception) {}
        th?.join(400)
        out(Color.BLACK, 0f)
        gatt?.close()
        proj?.stop()
        status = "Detenido"; color = Color.BLACK
        super.onDestroy()
    }
}
