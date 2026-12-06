package com.luces.musica

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.media.projection.MediaProjectionManager
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var pr: SharedPreferences
    private var acc = Color.parseColor("#7C4DFF")
    private val BG = Color.parseColor("#0E0E14")
    private val DIM = Color.parseColor("#B8B8C8")
    private val skin = ArrayList<() -> Unit>()
    private lateinit var aura: AuraView
    private lateinit var status: TextView
    private lateinit var deviceStatus: TextView
    private lateinit var cover: ImageView
    private lateinit var songT: TextView
    private lateinit var artist: TextView
    private lateinit var info: TextView
    private lateinit var seek: ProgressBar
    private lateinit var tCur: TextView
    private lateinit var tEnd: TextView
    private lateinit var playB: TextView
    private lateinit var recInfo: TextView
    private lateinit var dropTag: TextView
    private lateinit var spec: SpectrumView
    private lateinit var prev: View
    private var pending: (() -> Unit)? = null
    private var lastArt: Bitmap? = null
    private var lastSong = 0
    private var sleepSel = 0

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun tv(t: String, sz: Float = 15f, c: Int = Color.WHITE) = TextView(this).apply { text = t; textSize = sz; setTextColor(c) }
    private fun lab(t: String) = tv(t.uppercase(), 11f, DIM).apply { letterSpacing = 0.12f; setPadding(0, dp(14), 0, dp(2)) }
    private fun lp(w: Int, hh: Int, top: Int = 0) = LinearLayout.LayoutParams(w, hh).apply { topMargin = top }
    private fun reskin() = skin.forEach { it() }
    private fun dim(c: Int) = Color.rgb(Color.red(c) / 2, Color.green(c) / 2, Color.blue(c) / 2)

    // Efecto "liquid glass": relleno translúcido con degradado y borde de luz
    private fun glass(tint: Int = 0, r: Int = 22) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (tint == 0) intArrayOf(0x4DFFFFFF, 0x1AFFFFFF) else intArrayOf((tint and 0xFFFFFF) or (0xAA shl 24), (tint and 0xFFFFFF) or (0x55 shl 24))
    ).apply { cornerRadius = dp(r).toFloat(); setStroke(dp(1), 0x66FFFFFF) }

    private fun card(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = glass(0, 26); setPadding(dp(18), dp(8), dp(18), dp(16))
        v.forEach { addView(it) }; layoutParams = lp(-1, -2).apply { bottomMargin = dp(12) }
    }

    private fun btn(t: String, primary: Boolean = true, f: () -> Unit): TextView {
        val b = tv(t).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(14), dp(16), dp(14)); setOnClickListener { f() }; layoutParams = lp(-1, -2, dp(10)) }
        skin.add { b.background = glass(if (primary) acc else 0, 22) }
        return b
    }

    private fun slider(l: String, mx: Int, v: Int, track: Drawable? = null, f: (Int) -> Unit): LinearLayout {
        val sb = SeekBar(this).apply {
            this.max = mx; progress = v
            if (track != null) progressDrawable = track
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u) { f(p); save() } }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        skin.add { val cs = ColorStateList.valueOf(acc); sb.thumbTintList = cs; if (track == null) sb.progressTintList = cs }
        return LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = sb; setPadding(0, dp(8), 0, 0); addView(tv(l, 13f, DIM)); addView(sb) }
    }

    private fun chips(names: List<String>, sel: () -> Int, onSel: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val items = ArrayList<TextView>()
        fun paint() { items.forEachIndexed { i, t -> t.background = glass(if (i == sel()) acc else 0, 16) } }
        names.forEachIndexed { i, n ->
            val t = tv(n, 14f).apply { setPadding(dp(14), dp(9), dp(14), dp(9)); setOnClickListener { onSel(i); save(); paint() }; layoutParams = lp(-2, -2).apply { rightMargin = dp(8) } }
            items.add(t); row.addView(t)
        }
        skin.add { paint() }
        return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(0, dp(8), 0, 0); addView(row) }
    }

    private fun sw(t: String, on: Boolean, f: (Boolean) -> Unit) = Switch(this).apply {
        text = t; setTextColor(Color.WHITE); isChecked = on; setPadding(0, dp(12), 0, 0)
        setOnCheckedChangeListener { _, c -> f(c); save() }
    }

    private fun save() = pr.edit().putFloat("hue", LightService.mHue).putInt("sat", LightService.mSat).putInt("bri", LightService.mBri)
        .putInt("fx", LightService.mFx).putInt("spd", LightService.mSpeed).putInt("style", LightService.style).putInt("mfx", LightService.mfx)
        .putBoolean("art", LightService.useArt).putBoolean("on", LightService.mOn).putBoolean("auto", LightService.autoFx).putBoolean("drops", LightService.drops)
        .putInt("gr", LightService.gR).putInt("gg", LightService.gG).putInt("gb", LightService.gB).putInt("ord", LightService.order).putInt("gam", LightService.gamma10)
        .putInt("music_mid", LightService.musicMid).putInt("music_high", LightService.musicHigh).apply()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        pr = getSharedPreferences("p", 0)
        LightService.mHue = pr.getFloat("hue", 280f); LightService.mSat = pr.getInt("sat", 100); LightService.mBri = pr.getInt("bri", 100)
        LightService.mFx = pr.getInt("fx", 0); LightService.mSpeed = pr.getInt("spd", 50); LightService.style = pr.getInt("style", 1)
        LightService.mfx = pr.getInt("mfx", 0); LightService.useArt = pr.getBoolean("art", true); LightService.mOn = pr.getBoolean("on", true)
        LightService.autoFx = pr.getBoolean("auto", false); LightService.drops = pr.getBoolean("drops", true)
        LightService.gR = pr.getInt("gr", 100); LightService.gG = pr.getInt("gg", 100); LightService.gB = pr.getInt("gb", 100)
        LightService.order = pr.getInt("ord", 0); LightService.gamma10 = pr.getInt("gam", 14)
        LightService.musicMid = pr.getInt("music_mid", 70); LightService.musicHigh = pr.getInt("music_high", 35)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT

        // ----- Fondo animado estilo Apple Music: manchas de color de la portada que flotan y laten con el bajo -----
        aura = AuraView(this)

        // ----- Pestaña Música -----
        val side = resources.displayMetrics.widthPixels - dp(32)
        cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; background = glass(0, 32); elevation = dp(16).toFloat()
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(32).toFloat()) } }
            clipToOutline = true
        }
        skin.add { cover.outlineSpotShadowColor = acc; cover.outlineAmbientShadowColor = acc }
        songT = tv("Nada sonando", 26f).apply { typeface = Typeface.DEFAULT_BOLD; maxLines = 2; setPadding(0, dp(22), 0, 0) }
        artist = tv("Pulsa Iniciar y pon música", 17f, DIM)
        dropTag = tv("🔥  DROP", 14f).apply { typeface = Typeface.DEFAULT_BOLD; visibility = View.INVISIBLE; setPadding(0, dp(6), 0, 0) }
        info = tv("♪ — BPM", 13f, DIM)
        seek = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        skin.add { seek.progressTintList = ColorStateList.valueOf(acc) }
        tCur = tv("0:00", 12f, DIM); tEnd = tv("0:00", 12f, DIM).apply { gravity = Gravity.END }
        val times = LinearLayout(this).apply { addView(tCur, LinearLayout.LayoutParams(0, -2, 1f)); addView(tEnd, LinearLayout.LayoutParams(0, -2, 1f)) }
        fun tb(t: String, size: Float, f: () -> Unit) = tv(t, size).apply { gravity = Gravity.CENTER; setOnClickListener { f() }; layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply { leftMargin = dp(6); rightMargin = dp(6) } }
        playB = tb("▶", 30f) { LightService.inst?.transport(1) }
        val ctrls = LinearLayout(this).apply { setPadding(0, dp(12), 0, 0); addView(tb("⏮", 26f) { LightService.inst?.transport(0) }); addView(playB); addView(tb("⏭", 26f) { LightService.inst?.transport(2) }) }
        skin.add { for (i in 0 until ctrls.childCount) ctrls.getChildAt(i).background = glass(if (i == 1) acc else 0, 32) }
        spec = SpectrumView(this).apply { layoutParams = lp(-1, dp(90), dp(8)) }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(8)); layoutParams = lp(-1, -2).apply { bottomMargin = dp(8) }
            addView(cover, lp(side, side, dp(8))); addView(songT); addView(artist); addView(dropTag)
            addView(seek, lp(-1, dp(5), dp(14))); addView(times, lp(-1, -2, dp(4))); addView(ctrls)
        }
        status = tv("", 14f, Color.WHITE)
        recInfo = tv("Sin grabación", 13f, Color.WHITE).apply { setPadding(0, dp(8), 0, 0) }
        val music = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(hero)
            addView(btn("▶  Iniciar música") { startMusic() })
            addView(btn("■  Detener todo", false) { startService(Intent(this@MainActivity, LightService::class.java).setAction("STOP")) })
            addView(card(lab("Espectro en vivo"), spec, info).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14) })
            addView(card(lab("Estado"), status))
            addView(card(
                lab("Modo de interpretación"),
                chips(listOf("Show", "Pulso", "Paleta", "Arcoíris", "Fuego", "Rayos", "Respiración", "Fusión", "Espectro", "Ecualizador RGB", "Latido", "Chispas", "Estrobo", "Híbrido"), { LightService.mfx }) { LightService.mfx = it },
                lab("Estilo de reacción"),
                chips(listOf("Suave", "Normal", "Fuerte"), { LightService.style }) { LightService.style = it },
                lab("Color de las luces"),
                chips(listOf("De la portada", "Color fijo"), { if (LightService.useArt) 0 else 1 }) { LightService.useArt = it == 0 },
                lab("Ajustes del ritmo"),
                slider("Intensidad máxima", 100, pr.getInt("sens", 100)) { pr.edit().putInt("sens", it).apply() },
                slider("Precisión del pulso (más alto = exige golpes más claros)", 100, pr.getInt("prec", 60)) { pr.edit().putInt("prec", it).apply() },
                lab("Respuesta del modo híbrido"),
                tv("Los medios reaccionan a voces e instrumentos, pero no los separan como pistas independientes. Los agudos aportan brillo y detalle.", 12f, DIM),
                slider("Medios · voces e instrumentos", 100, LightService.musicMid) { LightService.musicMid = it },
                slider("Agudos · platos y detalles", 100, LightService.musicHigh) { LightService.musicHigh = it },
                sw("Auto-efectos (cambia cada 20 s)", LightService.autoFx) { LightService.autoFx = it },
                sw("Detector de drops (anticipación + estrobo + explosión)", LightService.drops) { LightService.drops = it }
            ))
        }

        // ----- Pestaña Control -----
        val rainbow = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(-65536, -256, -16711936, -16711681, -16776961, -65281, -65536)).apply { cornerRadius = dp(6).toFloat(); setSize(0, dp(10)) }
        val white = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(-1, Color.HSVToColor(floatArrayOf(LightService.mHue, 1f, 1f)))).apply { cornerRadius = dp(6).toFloat(); setSize(0, dp(10)) }
        val hueS = slider("Tono", 360, LightService.mHue.toInt(), rainbow) { LightService.mHue = it.toFloat() }
        val satS = slider("Saturación (0 = blanco)", 100, LightService.mSat, white) { LightService.mSat = it }
        val briS = slider("Brillo", 100, LightService.mBri) { LightService.mBri = it }
        val spdS = slider("Velocidad del efecto", 100, LightService.mSpeed) { LightService.mSpeed = it }
        val presets = LinearLayout(this).apply {
            setPadding(0, dp(6), 0, dp(4))
            listOf(0f to 100, 25f to 100, 55f to 100, 120f to 100, 180f to 100, 220f to 100, 280f to 100, 320f to 100, 0f to 0).forEach { (hu, sa) ->
                addView(View(this@MainActivity).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.HSVToColor(floatArrayOf(hu, sa / 100f, 1f))); setStroke(dp(2), 0x88FFFFFF.toInt()) }
                    setOnClickListener { LightService.mHue = hu; LightService.mSat = sa; (hueS.tag as SeekBar).progress = hu.toInt(); (satS.tag as SeekBar).progress = sa; save() }
                    layoutParams = lp(dp(32), dp(32)).apply { rightMargin = dp(8) }
                })
            }
        }
        fun saveScene(i: Int) { pr.edit().putString("sc$i", "${LightService.mHue},${LightService.mSat},${LightService.mBri},${LightService.mFx},${LightService.mSpeed}").apply(); Toast.makeText(this, "Escena ${i + 1} guardada", Toast.LENGTH_SHORT).show() }
        fun loadScene(i: Int) {
            val p = pr.getString("sc$i", null)?.split(",") ?: run { Toast.makeText(this, "Escena vacía", Toast.LENGTH_SHORT).show(); return }
            LightService.mHue = p[0].toFloat(); LightService.mSat = p[1].toInt(); LightService.mBri = p[2].toInt(); LightService.mFx = p[3].toInt(); LightService.mSpeed = p[4].toInt()
            (hueS.tag as SeekBar).progress = LightService.mHue.toInt(); (satS.tag as SeekBar).progress = LightService.mSat
            (briS.tag as SeekBar).progress = LightService.mBri; (spdS.tag as SeekBar).progress = LightService.mSpeed; save()
        }
        prev = View(this).apply { layoutParams = lp(-1, dp(70), dp(8)) }
        val control = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(card(lab("Vista previa de las luces"), prev, btn("🎛  Activar control manual") { startManual() }))
            addView(card(Switch(this@MainActivity).apply { text = "Luces encendidas"; setTextColor(Color.WHITE); setPadding(0, dp(12), 0, 0); isChecked = LightService.mOn; setOnCheckedChangeListener { _, c -> LightService.mOn = c; save() } },
                lab("Colores rápidos"), presets, hueS, satS, briS))
            addView(card(lab("Efectos"),
                chips(listOf("Fijo", "Respirar", "Estrobo", "Arcoíris", "Pulso", "Aleatorio", "Fuego", "Policía", "Tormenta", "Aurora", "Ola"), { LightService.mFx }) { LightService.mFx = it }, spdS))
            addView(card(lab("Escenas favoritas"), tv("Toca un número para cargar. Guarda el ajuste actual con el disquete.", 12f, DIM),
                chips(listOf("Escena 1", "Escena 2", "Escena 3"), { -1 }) { loadScene(it) },
                chips(listOf("💾 1", "💾 2", "💾 3"), { -1 }) { saveScene(it) }))
        }

        // ----- Pestaña Ajustes -----
        val ajustes = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(card(lab("Apagado automático"), tv("Apaga las luces solas pasado el tiempo. Ideal para dormir.", 12f, DIM),
                chips(listOf("Nunca", "15 min", "30 min", "1 h", "2 h"), { sleepSel }) {
                    sleepSel = it; LightService.sleepAt = if (it == 0) 0L else SystemClock.elapsedRealtime() + intArrayOf(0, 15, 30, 60, 120)[it] * 60000L
                }))
            addView(card(lab("Orden de color de la cinta"), tv("Pulsa Probar con las luces conectadas: deben salir rojo, verde y azul en ese orden. Si no, cambia el orden de color.", 12f, DIM),
                chips(listOf("RGB", "RBG", "GRB", "GBR", "BRG", "BGR"), { LightService.order }) { LightService.order = it },
                btn("Probar colores (rojo, verde, azul)", false) { LightService.testAt = SystemClock.elapsedRealtime() }))
            addView(card(lab("Diagnóstico para mejorar el ritmo"), tv("Con el modo música activo, pon una canción que no reaccione bien, pulsa Grabar y compártemelo: así afino el detector con tu música real.", 12f, DIM), recInfo,
                btn("⏺  Grabar 30 s", false) { LightService.recBuf = StringBuilder("t,v,rms,hi," + (0..15).joinToString(",") { "b$it" } + ",beat,drop\n"); LightService.recUntil = SystemClock.elapsedRealtime() + 30000L },
                btn("📤  Compartir registro", false) { shareLog() }))
            addView(card(lab("Balance y contraste"), tv("Las cintas mezclan mal algunos colores. Baja el canal que se pase.", 12f, DIM),
                slider("Rojo", 100, LightService.gR) { LightService.gR = it },
                slider("Verde", 100, LightService.gG) { LightService.gG = it },
                slider("Azul", 100, LightService.gB) { LightService.gB = it },
                slider("Contraste (más alto = bajadas más marcadas)", 20, LightService.gamma10 - 10) { LightService.gamma10 = it + 10 },
                btn("Restablecer calibración", false) { LightService.gR = 100; LightService.gG = 100; LightService.gB = 100; LightService.order = 0; LightService.gamma10 = 14; save(); recreate() }))
        }

        // ----- Dispositivos -----
        deviceStatus = tv(LightService.status, 15f, Color.WHITE)
        val devices = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(card(
                lab("Controlador Bluetooth"), deviceStatus,
                tv("Se conserva la comunicación BLE del proyecto original, pensada para familias de controladores usadas por Lotus Lantern. El dispositivo exacto se confirma al conectar.", 12f, DIM),
                btn("Conectar / buscar luces", true) { startManual() },
                btn("Detener conexión y efectos", false) { startService(Intent(this@MainActivity, LightService::class.java).setAction("STOP")) }
            ))
            addView(card(lab("Importante"), tv("Cierra Lotus Lantern mientras Flux Light controla la tira. Dos aplicaciones enviando órdenes al mismo controlador pueden interrumpirse entre sí.", 13f, DIM)))
        }

        // ----- Pestañas -----
        val panels = listOf(music, control, devices, ajustes)
        val tabs = LinearLayout(this)
        val tabViews = listOf("🎵 Music Sync", "✨ Light Studio", "⌁ Devices", "⚙ Settings").map { n -> tv(n, 11f).apply { gravity = Gravity.CENTER; setPadding(dp(2), dp(12), dp(2), dp(12)); maxLines = 1 } }
        var cur = 0
        fun paintTabs() { tabViews.forEachIndexed { i, t -> t.background = glass(if (i == cur) acc else 0, 18) } }
        fun show(i: Int) { cur = i; panels.forEachIndexed { k, p -> p.visibility = if (k == i) View.VISIBLE else View.GONE }; paintTabs() }
        skin.add { paintTabs() }
        tabViews.forEachIndexed { i, t -> t.setOnClickListener { show(i) }; tabs.addView(t, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(3); rightMargin = dp(3) }) }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(24)); panels.forEach { addView(it) } }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(48), dp(16), 0)
            addView(tv("Flux Light", 30f).apply { typeface = Typeface.DEFAULT_BOLD })
            addView(tv("Tu iluminación, interpretando cada canción", 13f, DIM).apply { setPadding(0, 0, 0, dp(14)) })
            addView(tabs); addView(ScrollView(this@MainActivity).apply { isVerticalScrollBarEnabled = false; addView(body) }, lp(-1, 0).apply { weight = 1f })
        }
        setContentView(FrameLayout(this).apply { setBackgroundColor(BG); addView(aura, -1, -1); addView(content, -1, -1) })
        show(0); reskin()
        tick(); animTick()
    }

    // Anima la portada al ritmo de los golpes de bajo
    private fun animTick() {
        val k = 1f + 0.06f * LightService.pulseLvl
        cover.scaleX = k; cover.scaleY = k
        h.postDelayed({ animTick() }, 33)
    }

    private fun fmt(ms: Long): String { val t = (ms / 1000).coerceAtLeast(0); return "${t / 60}:${(t % 60).toString().padStart(2, '0')}" }

    private fun tick() {
        status.text = LightService.status
        deviceStatus.text = LightService.status
        prev.background = GradientDrawable().apply { setColor(LightService.color); cornerRadius = dp(18).toFloat(); setStroke(dp(1), 0x66FFFFFF) }
        if (LightService.title.isNotEmpty()) { songT.text = LightService.title; artist.text = LightService.artist }
        val a = LightService.art; val sg = LightService.song
        if (a !== lastArt || sg != lastSong) {
            lastArt = a; lastSong = sg; acc = sg
            if (a != null) cover.setImageBitmap(a) else cover.setImageDrawable(null)
            reskin()
        }
        spec.color = acc
        val now = SystemClock.elapsedRealtime()
        val d = LightService.durMs
        val pos = LightService.posBase + (if (LightService.playing) now - LightService.posTime else 0L)
        seek.progress = if (d > 0) (1000L * pos.coerceIn(0L, d) / d).toInt() else 0
        tCur.text = fmt(pos); tEnd.text = fmt(d)
        playB.text = if (LightService.playing) "⏸" else "▶"
        val inDrop = now - LightService.dropAt < 3000
        dropTag.text = if (inDrop) "🔥  DROP" else "⚡  SUBIENDO…"
        dropTag.visibility = if (inDrop || LightService.buildUp) View.VISIBLE else View.INVISIBLE
        val rbf = LightService.recBuf
        recInfo.text = if (rbf == null) "Sin grabación" else if (now < LightService.recUntil) "Grabando… quedan ${(LightService.recUntil - now) / 1000} s (con el modo música activo)" else "Listo: ${rbf.length / 1024} KB. Pulsa Compartir"
        info.text = "♪ " + (if (LightService.bpm > 0) "${LightService.bpm} BPM" else "— BPM") + "   ·   " + (if (LightService.mode == "music") "Reaccionando a la música" else "Música detenida")
        h.postDelayed({ tick() }, 300)
    }

    private fun shareLog() {
        val rb = LightService.recBuf
        if (rb == null || rb.length < 100) { Toast.makeText(this, "Primero graba con el modo música activo", Toast.LENGTH_LONG).show(); return }
        val f = java.io.File(cacheDir, "diagnostico.csv"); f.writeText(rb.toString())
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "com.luces.musica.fp", f)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir registro"))
    }

    private fun perms(next: () -> Unit) {
        val need = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 31) { need += Manifest.permission.BLUETOOTH_SCAN; need += Manifest.permission.BLUETOOTH_CONNECT }
        else need += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        val miss = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (miss.isNotEmpty()) { pending = next; requestPermissions(miss.toTypedArray(), 1) } else next()
    }

    private fun startManual() = perms { startForegroundService(Intent(this, LightService::class.java).setAction("MANUAL")) }

    private fun startMusic() = perms {
        val en = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        if (en == null || !en.contains(packageName)) {
            Toast.makeText(this, "Activa el acceso a notificaciones para Luces (así leo la portada)", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } else {
            @Suppress("DEPRECATION")
            startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 2)
        }
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        val n = pending; pending = null; n?.invoke()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(rc: Int, res: Int, d: Intent?) {
        super.onActivityResult(rc, res, d)
        if (rc == 2 && res == RESULT_OK && d != null)
            startForegroundService(Intent(this, LightService::class.java).putExtra("code", res).putExtra("data", d))
    }
}

// Fondo animado: manchas de color de la portada que flotan lento, laten con el bajo y explotan en los drops
class AuraView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cur = IntArray(4) { Color.parseColor("#3A2470") }
    private val idle = intArrayOf(Color.parseColor("#6A3DE8"), Color.parseColor("#2E7CF6"), Color.parseColor("#D13FA8"), Color.parseColor("#17B8A6"))
    private var t = 0f
    private fun mixC(a: Int, b: Int, k: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt())

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val src = if (LightService.title.isEmpty()) idle else LightService.pal
        val flare = if (SystemClock.elapsedRealtime() - LightService.dropAt < 2500) 0.35f else 0f
        t += 0.012f
        c.drawColor(Color.parseColor("#0A0A10"))
        for (i in 0 until 4) {
            cur[i] = mixC(cur[i], src[i % src.size], 0.03f)
            val x = w * (0.5f + 0.45f * sin(t * (0.7f + i * 0.31f) + i * 1.9f))
            val y = h * (0.5f + 0.45f * cos(t * (0.55f + i * 0.27f) + i * 2.3f))
            val r = max(w, h) * (0.5f + 0.1f * LightService.pulseLvl + flare)
            p.shader = RadialGradient(x, y, r, Color.argb(165, Color.red(cur[i]), Color.green(cur[i]), Color.blue(cur[i])), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
        }
        c.drawColor(Color.argb(80, 0, 0, 0))
        postInvalidateDelayed(33)
    }
}

// Espectro en vivo: 16 barras de vidrio que suben con cada frecuencia
class SpectrumView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var color = Color.WHITE
    override fun onDraw(c: Canvas) {
        val b = LightService.bands; val n = b.size
        val gap = width * 0.015f; val bw = (width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val v = b[i].coerceIn(0f, 1f)
            val hgt = max(height * 0.06f, height * v)
            p.color = Color.argb(70 + (v * 185).toInt(), Color.red(color), Color.green(color), Color.blue(color))
            val x = i * (bw + gap)
            c.drawRoundRect(x, height - hgt, x + bw, height.toFloat(), bw / 2, bw / 2, p)
        }
        postInvalidateDelayed(33)
    }
}
