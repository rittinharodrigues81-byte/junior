package com.bongocat.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.webkit.WebViewAssetLoader
import kotlin.math.hypot

/**
 * Serviço de acessibilidade: fica ligado mesmo com o app fechado, recebe as teclas físicas (e, no Android 14+,
 * o mouse) de QUALQUER app/jogo e mostra o gatinho numa janela por cima de tudo.
 * O gato, o teclado e o mouse são a arte original do BongoCat (Live2D), desenhada por um WebView.
 */
class CatService : AccessibilityService() {

    companion object {
        const val ARQUIVO = "gatinho_ajustes"
        const val ESCALA = "escala"          // 0.5 a 2.0
        const val FX = "fx"                  // posição horizontal: 0 = esquerda, 1 = direita
        const val FY = "fy"                  // posição vertical: 0 = topo, 1 = embaixo
        const val MODELO = "modelo"          // "standard" (mouse + teclado) ou "keyboard" (teclado + setas)
        const val LER_MOUSE = "ler_mouse"    // Android 14+: a pata acompanha o mouse (ver aviso no LEIA-ME)
        const val MOVER = "mover"            // true = modo mover (arraste com o dedo)
        const val LEVE = "leve"              // modo leve: menos CPU/memória (menos quadros por segundo)
        const val STATUS = "status"          // último estado do Live2D, mostrado no app
        private const val URL_BASE = "https://appassets.androidplatform.net/assets/web/index.html"
        private const val TAG = "Gatinho"
        @Volatile var teclasRecebidas = 0       // diagnóstico mostrado em "Entrada e interação"
        @Volatile var mouseRecebidos = 0

        // Teclas do Android -> nome da imagem da tecla na arte original
        private val NOMES: Map<Int, String> = buildMap {
            for (i in 0..25) put(KeyEvent.KEYCODE_A + i, "Key${'A' + i}")
            for (i in 0..9) put(KeyEvent.KEYCODE_0 + i, "Num$i")
            put(KeyEvent.KEYCODE_SPACE, "Space"); put(KeyEvent.KEYCODE_ENTER, "Enter"); put(KeyEvent.KEYCODE_NUMPAD_ENTER, "Enter")
            put(KeyEvent.KEYCODE_ESCAPE, "Escape"); put(KeyEvent.KEYCODE_TAB, "Tab"); put(KeyEvent.KEYCODE_DEL, "Backspace")
            put(KeyEvent.KEYCODE_FORWARD_DEL, "Delete"); put(KeyEvent.KEYCODE_CAPS_LOCK, "CapsLock")
            put(KeyEvent.KEYCODE_SHIFT_LEFT, "ShiftLeft"); put(KeyEvent.KEYCODE_SHIFT_RIGHT, "ShiftRight")
            put(KeyEvent.KEYCODE_CTRL_LEFT, "ControlLeft"); put(KeyEvent.KEYCODE_CTRL_RIGHT, "ControlRight")
            put(KeyEvent.KEYCODE_ALT_LEFT, "AltLeft"); put(KeyEvent.KEYCODE_ALT_RIGHT, "AltRight")
            put(KeyEvent.KEYCODE_META_LEFT, "Meta"); put(KeyEvent.KEYCODE_META_RIGHT, "Meta")
            put(KeyEvent.KEYCODE_GRAVE, "BackQuote"); put(KeyEvent.KEYCODE_SLASH, "Slash")
            put(KeyEvent.KEYCODE_DPAD_UP, "UpArrow"); put(KeyEvent.KEYCODE_DPAD_DOWN, "DownArrow")
            put(KeyEvent.KEYCODE_DPAD_LEFT, "LeftArrow"); put(KeyEvent.KEYCODE_DPAD_RIGHT, "RightArrow")
        }
    }

    // ===== CONFIGURAÇÕES =====
    private val larguraDp = 260               // tamanho base (100%); a altura segue a proporção 612x354 da arte
    private val proporcao = 354f / 612f
    private val tempoMoverMs = 15_000L        // modo mover desliga sozinho
    // =========================

    private lateinit var prefs: SharedPreferences
    private var wm: WindowManager? = null
    private var web: WebView? = null
    private var moldura: FrameLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var pronto = false
    private val handler = Handler(Looper.getMainLooper())
    private var moverAtivo = false
    private var arrastandoDedo = false
    private var dedoX = 0f
    private var dedoY = 0f
    private val sairDoMover = Runnable { definirModoMover(false) }

    // mouse
    private var ultimoX = Float.NaN
    private var ultimoY = Float.NaN
    private var arrastandoMouse = false
    private var mx = 0f
    private var my = 0f
    private var mb = 0
    private var envioPendente = false
    private var larguraTela = 1                // tamanho da tela guardado (atualizado ao girar), evita consultar o sistema a cada mouse
    private var alturaTela = 1
    private var enviadoX = Float.NaN
    private var enviadoY = Float.NaN
    private var enviadoB = -1
    private var ultimoEnvio = 0L
    private val intervaloMouseMs = 30L             // posição do mouse -> gato: ~33 vezes por segundo (o gato suaviza o resto)
    private val enviarMouse = Runnable {
        envioPendente = false
        if (mx == enviadoX && my == enviadoY && mb == enviadoB) return@Runnable     // nada mudou: não incomoda o gato
        enviadoX = mx; enviadoY = my; enviadoB = mb
        ultimoEnvio = android.os.SystemClock.uptimeMillis()
        val w = larguraTela.coerceAtLeast(1); val h = alturaTela.coerceAtLeast(1)
        js("bongo.mouse(${mx / w},${my / h},${if (mb and MotionEvent.BUTTON_PRIMARY != 0) 1 else 0},${if (mb and MotionEvent.BUTTON_SECONDARY != 0) 1 else 0})")
    }

    // repasse do mouse como toque (só com "Mouse do gatinho" ligado)
    private var repasse = 0; private var repX = 0f; private var repY = 0f
    private var pendX = 0f; private var pendY = 0f; private var ultX = 0f; private var ultY = 0f
    private var fluxo: GestureDescription.StrokeDescription? = null
    private var enviando = false; private var terminar = false
    private var acumV = 0f; private var acumH = 0f; private var ultimaRolagem = 0L
    private val retorno = object : GestureResultCallback() {
        override fun onCompleted(g: GestureDescription?) {
            enviando = false
            if (terminar) continuarFluxo(true)
            else if (repasse != 0 && fluxo != null && (pendX != ultX || pendY != ultY)) continuarFluxo(false)
        }
        override fun onCancelled(g: GestureDescription?) { enviando = false; fluxo = null; terminar = false }
    }

    private val ouvintePrefs = SharedPreferences.OnSharedPreferenceChangeListener { _, chave ->
        when (chave) {
            ESCALA -> aplicarGeometria()
            FX, FY -> if (!arrastandoDedo && !arrastandoMouse) aplicarGeometria()
            MODELO -> { recarregar(); DiscordBridge.modeloMudou() }
            LEVE -> recarregar()
            LER_MOUSE -> aplicarLerMouse()
            MOVER -> definirModoMover(prefs.getBoolean(MOVER, false))
        }
    }

    inner class PonteJs {
        @JavascriptInterface
        fun status(ok: Boolean, texto: String) {
            Log.d(TAG, "status ok=$ok: $texto")
            prefs.edit().putString(STATUS, (if (ok) "✔ " else "✖ ") + texto).apply()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = getSharedPreferences(ARQUIVO, Context.MODE_PRIVATE)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        if (moldura != null) {                  // o sistema reconectou o serviço: não cria 2ª janela/WebView (seria um gato duplicado)
            aplicarLerMouse(); aplicarGeometria(); return
        }
        aplicarLerMouse()

        // Janela do gatinho: por cima de tudo, sem foco e sem captar toque (o jogo continua jogável)
        val l = WindowManager.LayoutParams(
            10, 10, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        l.gravity = Gravity.TOP or Gravity.START
        lp = l

        val caixa = FrameLayout(this)
        moldura = caixa
        web = criarWeb().also { caixa.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
        aplicarGeometria(adicionar = true)
        prefs.registerOnSharedPreferenceChangeListener(ouvintePrefs)
        DiscordBridge.adquirir(this, "servico")    // gatinho na tela = "Jogando Bongo Cat Mobile" (se a conta estiver conectada)
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun criarWeb(): WebView {
        val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        return WebView(ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault)).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false          // o gato não guarda nada no WebView
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportZoom(false)
            settings.setGeolocationEnabled(false)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            addJavascriptInterface(PonteJs(), "GatoNativo")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                    loader.shouldInterceptRequest(r.url)
                override fun onPageFinished(v: WebView, url: String) { pronto = true }
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                    Log.e(TAG, "WebView caiu; recarregando")
                    handler.post { recriarWeb() }
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean { Log.d(TAG, "js: ${m.message()}"); return true }
            }
            setOnTouchListener { _, ev -> if (moverAtivo) { arrastarDedo(ev); true } else false }
            loadUrl(urlPagina())
        }
    }

    private fun recriarWeb() {
        val caixa = moldura ?: return
        pronto = false
        web?.let { caixa.removeView(it); it.destroy() }
        web = criarWeb().also { caixa.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
    }

    private fun recarregar() {
        pronto = false
        web?.loadUrl(urlPagina())
    }

    private fun urlPagina() = "$URL_BASE?model=${prefs.getString(MODELO, "standard")}" + if (prefs.getBoolean(LEVE, false)) "&lite=1" else ""

    private fun js(codigo: String) { if (pronto) web?.evaluateJavascript(codigo, null) }

    // ---------- Tela, tamanho e posição ----------
    private fun tela(): Pair<Int, Int> {
        val m = wm ?: return 1 to 1
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = m.currentWindowMetrics.bounds; b.width() to b.height()
        } else {
            val d = DisplayMetrics()
            @Suppress("DEPRECATION") m.defaultDisplay.getRealMetrics(d)
            d.widthPixels to d.heightPixels
        }
    }

    /** Aplica tamanho e posição (guardada em proporção da tela, então gira junto com o celular). */
    private fun aplicarGeometria(adicionar: Boolean = false) {
        val l = lp ?: return
        val caixa = moldura ?: return
        val (sw, sh) = tela()
        larguraTela = sw; alturaTela = sh
        val esc = prefs.getFloat(ESCALA, 1f).coerceIn(0.5f, 2f)
        l.width = (larguraDp * resources.displayMetrics.density * esc).toInt().coerceIn(1, sw)
        l.height = (l.width * proporcao).toInt().coerceIn(1, sh)
        l.x = (prefs.getFloat(FX, 0.98f).coerceIn(0f, 1f) * (sw - l.width)).toInt()
        l.y = (prefs.getFloat(FY, 0.98f).coerceIn(0f, 1f) * (sh - l.height)).toInt()
        try { if (adicionar) wm?.addView(caixa, l) else wm?.updateViewLayout(caixa, l) } catch (e: Exception) { Log.e(TAG, "janela", e) }
    }

    // O celular girou: refaz o tamanho/posição para a nova tela (duas vezes, porque a tela leva um instante para trocar)
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::prefs.isInitialized) return
        aplicarGeometria()
        handler.postDelayed({ aplicarGeometria() }, 350)
    }

    private fun salvarPosicao() {
        val l = lp ?: return
        val (sw, sh) = tela()
        val fx = if (sw > l.width) l.x.toFloat() / (sw - l.width) else 1f
        val fy = if (sh > l.height) l.y.toFloat() / (sh - l.height) else 1f
        prefs.edit().putFloat(FX, fx.coerceIn(0f, 1f)).putFloat(FY, fy.coerceIn(0f, 1f)).apply()
    }

    private fun deslocar(dx: Float, dy: Float) {
        val l = lp ?: return
        val (sw, sh) = tela()
        l.x = (l.x + dx).toInt().coerceIn(0, maxOf(0, sw - l.width))
        l.y = (l.y + dy).toInt().coerceIn(0, maxOf(0, sh - l.height))
        moldura?.let { try { wm?.updateViewLayout(it, l) } catch (_: Exception) { } }
    }

    /** Modo mover: a janela passa a receber o dedo (borda laranja) para ser arrastada; depois volta a ignorar toques. */
    private fun definirModoMover(ativo: Boolean) {
        if (ativo == moverAtivo) return
        moverAtivo = ativo
        handler.removeCallbacks(sairDoMover)
        val l = lp ?: return
        val caixa = moldura ?: return
        l.flags = if (ativo) l.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                  else l.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        caixa.background = if (ativo) GradientDrawable().apply {
            setStroke(6, Color.parseColor("#FF9800"), 18f, 12f); setColor(Color.argb(40, 255, 152, 0))
        } else null
        try { wm?.updateViewLayout(caixa, l) } catch (_: Exception) { }
        if (ativo) handler.postDelayed(sairDoMover, tempoMoverMs) else {
            salvarPosicao()
            prefs.edit().putBoolean(MOVER, false).apply()
        }
    }

    private fun arrastarDedo(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { arrastandoDedo = true; dedoX = ev.rawX; dedoY = ev.rawY
                handler.removeCallbacks(sairDoMover) }
            MotionEvent.ACTION_MOVE -> if (arrastandoDedo) { deslocar(ev.rawX - dedoX, ev.rawY - dedoY); dedoX = ev.rawX; dedoY = ev.rawY }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { arrastandoDedo = false; definirModoMover(false) }
        }
    }

    // ---------- Teclado físico ----------
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val nome = NOMES[event.keyCode]
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                if (event.keyCode == KeyEvent.KEYCODE_M && event.isCtrlPressed && event.isAltPressed)
                    prefs.edit().putBoolean(MOVER, !moverAtivo).apply()      // atalho: Ctrl + Alt + M
                teclasRecebidas++
                if (nome != null) js("bongo.key('$nome',true)")
            }
            KeyEvent.ACTION_UP -> if (nome != null) js("bongo.key('$nome',false)")
        }
        return false   // a tecla continua indo normalmente para o jogo
    }

    // ---------- Mouse (Android 14+) ----------
    private fun aplicarLerMouse() {
        if (Build.VERSION.SDK_INT < 34) return
        definirFontesMouse(prefs.getBoolean(LER_MOUSE, false))
    }

    @RequiresApi(34)
    private fun definirFontesMouse(ligado: Boolean) {
        val info = serviceInfo ?: return
        info.setMotionEventSources(if (ligado) InputDevice.SOURCE_MOUSE else 0)
        serviceInfo = info
        if (!ligado) {
            ultimoX = Float.NaN; ultimoY = Float.NaN
            repasse = 0; fluxo = null; enviando = false; terminar = false; arrastandoMouse = false
        }
    }

    override fun onMotionEvent(event: MotionEvent) {
        mouseRecebidos++
        val x = event.x; val y = event.y
        val botoes = event.buttonState
        val primario = (botoes and MotionEvent.BUTTON_PRIMARY) != 0
        val secundario = (botoes and MotionEvent.BUTTON_SECONDARY) != 0
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) repassarRolagem(event)

        // botão esquerdo apertado em cima do gatinho: arrasta o gatinho
        if (primario && !arrastandoMouse && repasse == 0 && sobreOGato(x, y)) arrastandoMouse = true
        if (arrastandoMouse) {
            if (primario) { if (!ultimoX.isNaN()) deslocar(x - ultimoX, y - ultimoY) }
            else { arrastandoMouse = false; salvarPosicao() }
        } else {
            val botao = if (primario) 1 else if (secundario) 2 else 0
            if (repasse == 0 && botao != 0) iniciarRepasse(botao, x, y)
            else if (repasse != 0 && botao == 0) terminarRepasse(x, y)
            else if (repasse != 0) moverRepasse(x, y)
        }
        ultimoX = x; ultimoY = y
        mx = x; my = y; mb = if (arrastandoMouse) 0 else botoes
        if (!envioPendente) {
            envioPendente = true
            val espera = (intervaloMouseMs - (android.os.SystemClock.uptimeMillis() - ultimoEnvio)).coerceAtLeast(0L)
            handler.postDelayed(enviarMouse, espera)
        }
    }

    private fun sobreOGato(x: Float, y: Float): Boolean {
        val l = lp ?: return false
        return x >= l.x && x <= l.x + l.width && y >= l.y && y <= l.y + l.height
    }

    private fun iniciarRepasse(botao: Int, x: Float, y: Float) {
        repasse = botao; repX = x; repY = y; pendX = x; pendY = y
        fluxo = null; enviando = false; terminar = false
    }
    private fun moverRepasse(x: Float, y: Float) {
        pendX = x; pendY = y
        if (fluxo == null) { if (!enviando && hypot(x - repX, y - repY) > 10f) iniciarFluxo() }
        else if (!enviando) continuarFluxo(false)
    }
    private fun terminarRepasse(x: Float, y: Float) {
        val botao = repasse; repasse = 0; pendX = x; pendY = y
        if (fluxo == null) { if (botao == 1) tocar(repX, repY) else performGlobalAction(GLOBAL_ACTION_BACK) }
        else { terminar = true; if (!enviando) continuarFluxo(true) }
    }
    private fun iniciarFluxo() {
        val c = Path().apply { moveTo(repX, repY); lineTo(pendX, pendY) }
        val traco = GestureDescription.StrokeDescription(c, 0L, 16L, true)
        fluxo = traco; ultX = pendX; ultY = pendY; enviando = true
        if (!dispatchGesture(GestureDescription.Builder().addStroke(traco).build(), retorno, null)) { enviando = false; fluxo = null }
    }
    private fun continuarFluxo(fim: Boolean) {
        val anterior = fluxo ?: return
        val c = Path().apply { moveTo(ultX, ultY); lineTo(pendX, pendY) }
        val traco = anterior.continueStroke(c, 0L, 16L, !fim)
        ultX = pendX; ultY = pendY; enviando = true
        if (fim) { fluxo = null; terminar = false } else fluxo = traco
        if (!dispatchGesture(GestureDescription.Builder().addStroke(traco).build(), retorno, null)) { enviando = false; fluxo = null; terminar = false }
    }
    private fun tocar(x: Float, y: Float) {
        val c = Path().apply { moveTo(x, y) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(c, 0L, 30L)).build(), null, null)
    }
    private fun repassarRolagem(event: MotionEvent) {
        acumV += event.getAxisValue(MotionEvent.AXIS_VSCROLL); acumH += event.getAxisValue(MotionEvent.AXIS_HSCROLL)
        val agora = android.os.SystemClock.uptimeMillis()
        if (agora - ultimaRolagem < 50L) return
        ultimaRolagem = agora
        val (sw, sh) = tela()
        val dy = (acumV * 260f).coerceIn(-700f, 700f); val dx = (acumH * 260f).coerceIn(-700f, 700f)
        acumV = 0f; acumH = 0f
        if (dx == 0f && dy == 0f) return
        val c = Path().apply { moveTo(event.x, event.y); lineTo((event.x - dx).coerceIn(0f, sw - 1f), (event.y + dy).coerceIn(0f, sh - 1f)) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(c, 0L, 90L)).build(), null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* não usado */ }
    override fun onInterrupt() { /* não usado */ }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        DiscordBridge.liberar("servico")
        if (::prefs.isInitialized) prefs.unregisterOnSharedPreferenceChangeListener(ouvintePrefs)
        try { moldura?.let { wm?.removeView(it) } } catch (_: Exception) { }
        web?.destroy(); web = null; moldura = null
        super.onDestroy()
    }
}
