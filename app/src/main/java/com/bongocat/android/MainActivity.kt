package com.bongocat.android

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat

/**
 * Painel de configurações no estilo do BongoCat de PC: lista de páginas (Aparência e idioma, Biblioteca de modelos,
 * Janela do modelo, Entrada e interação, App e sistema, Sobre) e, em cada página, grupos com linhas "título + controle".
 * O gatinho em si fica numa janela flutuante controlada pelo CatService.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var prefs: SharedPreferences
    private lateinit var corpo: ScrollView
    private lateinit var titulo: TextView
    private lateinit var voltar: TextView
    private var pagina = -1                       // -1 = lista de páginas
    private val handler = Handler(Looper.getMainLooper())
    private var atualizador: Runnable? = null

    // Cores (claro / escuro), no estilo do painel de PC
    private var escuro = false
    private val fundo get() = if (escuro) 0xFF09090B.toInt() else 0xFFF4F4F5.toInt()
    private val cartao get() = if (escuro) 0xFF18181B.toInt() else 0xFFFFFFFF.toInt()
    private val borda get() = if (escuro) 0xFF27272A.toInt() else 0xFFE4E4E7.toInt()
    private val corTexto get() = if (escuro) 0xFFFAFAFA.toInt() else 0xFF18181B.toInt()
    private val suave get() = if (escuro) 0xFFA1A1AA.toInt() else 0xFF71717A.toInt()
    private val destaque get() = if (escuro) 0xFF3B82F6.toInt() else 0xFF2563EB.toInt()

    private val paginas = listOf("Aparência e idioma", "Biblioteca de modelos", "Janela do modelo",
        "Entrada e interação", "Discord", "App e sistema", "Sobre")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = getSharedPreferences(CatService.ARQUIVO, MODE_PRIVATE)
        AppCompatDelegate.setDefaultNightMode(when (prefs.getInt("tema", 0)) {
            1 -> AppCompatDelegate.MODE_NIGHT_NO; 2 -> AppCompatDelegate.MODE_NIGHT_YES; else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM })
        super.onCreate(savedInstanceState)
        escuro = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        val raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(fundo) }
        // Barra de cima
        val barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cartao); setPadding(dp(8), dp(12), dp(16), dp(12))
        }
        voltar = TextView(this).apply {
            text = "‹"; textSize = 28f; setTextColor(corTexto); setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { mostrarLista() }
        }
        titulo = TextView(this).apply { textSize = 18f; setTypeface(typeface, Typeface.BOLD); setTextColor(corTexto) }
        barra.addView(voltar); barra.addView(titulo)
        raiz.addView(barra)
        raiz.addView(View(this).apply { setBackgroundColor(borda) }, LinearLayout.LayoutParams(-1, 1))
        corpo = ScrollView(this)
        raiz.addView(corpo, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (pagina >= 0) mostrarLista() else finish() }
        })
        mostrarLista()
    }

    override fun onResume() {
        super.onResume()
        DiscordBridge.adquirir(this, "app")      // app aberto = presença do Discord ligada (se houver conta conectada)
        if (pagina < 0) mostrarLista() else mostrarPagina(pagina)
    }
    override fun onPause() { super.onPause(); parar(); DiscordBridge.liberar("app") }
    private fun parar() { atualizador?.let { handler.removeCallbacks(it) }; atualizador = null }

    // ---------- Peças de interface ----------
    private fun fundoArredondado(cor: Int, raio: Int = 10, contorno: Int? = borda) = GradientDrawable().apply {
        setColor(cor); cornerRadius = dp(raio).toFloat(); if (contorno != null) setStroke(dp(1), contorno)
    }
    private fun texto(t: String, tam: Float, cor: Int, negrito: Boolean = false) = TextView(this).apply {
        text = t; textSize = tam; setTextColor(cor); if (negrito) setTypeface(typeface, Typeface.BOLD)
    }
    /** Linha "título (+ descrição) à esquerda, controle à direita". */
    private fun linha(tit: String, desc: String? = null, controle: View? = null, aoTocar: (() -> Unit)? = null): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(texto(tit, 16f, corTexto))
        if (desc != null) col.addView(texto(desc, 13f, suave).apply { setPadding(0, dp(2), 0, 0) })
        l.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (controle != null) l.addView(controle)
        if (aoTocar != null) l.setOnClickListener { aoTocar() }
        return l
    }
    /** Grupo (cartão com bordas) com título opcional em cima, linhas separadas por filetes. */
    private fun grupo(tit: String?, vararg linhas: View): View {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(16)) }
        if (tit != null) c.addView(texto(tit, 13f, suave, true).apply { setPadding(dp(4), 0, 0, dp(6)) })
        val cartaoView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = fundoArredondado(cartao) }
        linhas.forEachIndexed { i, v ->
            if (i > 0) cartaoView.addView(View(this).apply { setBackgroundColor(borda) }, LinearLayout.LayoutParams(-1, 1))
            cartaoView.addView(v)
        }
        c.addView(cartaoView)
        return c
    }
    private fun chave(ligada: Boolean, ativa: Boolean = true, aoMudar: (Boolean) -> Unit) = SwitchCompat(this).apply {
        isChecked = ligada; isEnabled = ativa; setOnCheckedChangeListener { _, on -> aoMudar(on) }
    }
    private fun botao(t: String, aoTocar: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 14f; setTextColor(corTexto)
        background = fundoArredondado(cartao, 8); setOnClickListener { aoTocar() }
    }
    private fun segmentos(opcoes: List<String>, atual: Int, aoEscolher: (Int) -> Unit): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; background = fundoArredondado(fundo, 8) }
        opcoes.forEachIndexed { i, nome ->
            l.addView(TextView(this).apply {
                text = nome; textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(10), dp(8), dp(10), dp(8))
                if (i == atual) { setTextColor(Color.WHITE); background = fundoArredondado(destaque, 8, null) } else setTextColor(corTexto)
                setOnClickListener { aoEscolher(i) }
            })
        }
        return l
    }
    private fun servicoLigado() = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
        .contains("$packageName/${CatService::class.java.name}")

    private fun mostrar(conteudo: LinearLayout) {
        conteudo.setPadding(dp(16), dp(16), dp(16), dp(24))
        corpo.removeAllViews(); corpo.addView(conteudo)
    }
    private fun novoConteudo() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    // ---------- Lista de páginas ----------
    private fun mostrarLista() {
        parar(); pagina = -1
        titulo.text = "Configurações do BongoCat"; voltar.visibility = View.GONE
        val c = novoConteudo()
        val ligado = servicoLigado()
        val live = prefs.getString(CatService.STATUS, null)
        c.addView(grupo(null, linha(if (ligado) "● Gatinho ligado na tela" else "○ Gatinho desligado",
            if (ligado) "Fica por cima de jogos e apps, mesmo com este app fechado." else "Ative em App e sistema → Ativar o gatinho."),
            linha("Live2D (animação do gato)", live ?: "Sem informação ainda: ligue o gatinho.")))
        val itens = paginas.mapIndexed { i, nome ->
            linha(nome, null, texto("›", 20f, suave)) { mostrarPagina(i) }
        }
        c.addView(grupo(null, *itens.toTypedArray()))
        mostrar(c)
    }

    private fun mostrarPagina(i: Int) {
        parar(); pagina = i
        titulo.text = paginas[i]; voltar.visibility = View.VISIBLE
        val c = novoConteudo()
        when (i) {
            0 -> paginaAparencia(c)
            1 -> paginaModelos(c)
            2 -> paginaJanela(c)
            3 -> paginaEntrada(c)
            4 -> paginaDiscord(c)
            5 -> paginaSistema(c)
            else -> paginaSobre(c)
        }
        mostrar(c)
    }

    private fun paginaAparencia(c: LinearLayout) {
        val atual = prefs.getInt("tema", 0)
        c.addView(grupo(null, linha("Tema", null, segmentos(listOf("Sistema", "Claro", "Escuro"), atual) {
            prefs.edit().putInt("tema", it).apply(); recreate()
        })))
        c.addView(grupo(null, linha("Idioma", null, texto("Português", 14f, suave))))
    }

    private fun paginaModelos(c: LinearLayout) {
        val atual = prefs.getString(CatService.MODELO, "standard")
        val cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for ((id, nome, desc) in listOf(Triple("standard", "Mouse e teclado", "Gato com mesa de mouse e teclado"),
            Triple("keyboard", "Teclado e setas", "Gato com teclado e setas"))) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8))
                background = fundoArredondado(cartao, 10, if (id == atual) destaque else borda)
                setOnClickListener { prefs.edit().putString(CatService.MODELO, id).apply(); mostrarPagina(1) }
            }
            val img = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(0xFF7FA6D1.toInt()) }
            try { assets.open("web/models/$id/resources/cover.png").use { img.setImageBitmap(BitmapFactory.decodeStream(it)) } } catch (_: Exception) { }
            card.addView(img, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
            val rodape = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(8), dp(4), 0) }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(texto(nome, 16f, corTexto, true)); col.addView(texto(desc, 13f, suave))
            rodape.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (id == atual) rodape.addView(texto("Em uso", 12f, Color.WHITE).apply { background = fundoArredondado(destaque, 6, null); setPadding(dp(8), dp(3), dp(8), dp(3)) })
            card.addView(rodape)
            cards.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
        c.addView(cards)
    }

    private fun paginaJanela(c: LinearLayout) {
        val esc = prefs.getFloat(CatService.ESCALA, 1f).coerceIn(0.5f, 2f)
        val valor = texto("${(esc * 100).toInt()}%", 14f, suave)
        val barra = SeekBar(this).apply {
            max = 150; progress = (esc * 100).toInt() - 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, user: Boolean) {
                    valor.text = "${v + 50}%"; prefs.edit().putFloat(CatService.ESCALA, (v + 50) / 100f).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val linhaEscala = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(10)) }
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        topo.addView(texto("Escala da janela", 16f, corTexto), LinearLayout.LayoutParams(0, -2, 1f)); topo.addView(valor)
        linhaEscala.addView(topo); linhaEscala.addView(barra)
        c.addView(grupo("Aparência da janela", linhaEscala))
        c.addView(grupo("Desempenho da janela",
            linha("Modo leve", "Menos CPU, bateria e memória: o gato usa menos quadros por segundo e resolução menor. " +
                "Bom para celular fraco e jogo pesado. Desligado (padrão) = animação completa e fiel ao original; ligado = animação menos suave.",
                chave(prefs.getBoolean(CatService.LEVE, false)) { prefs.edit().putBoolean(CatService.LEVE, it).apply() })))
        c.addView(grupo("Comportamento da janela",
            linha("Mover a janela", "Arraste o gatinho com o dedo (15 s). Atalho com teclado: Ctrl + Alt + M.", botao("Mover") {
                if (servicoLigado()) prefs.edit().putBoolean(CatService.MOVER, true).apply() }),
            linha("Posição inicial", "Volta ao canto inferior direito.", botao("Voltar") {
                prefs.edit().putFloat(CatService.FX, 0.98f).putFloat(CatService.FY, 0.98f).apply() })))
    }

    private fun paginaEntrada(c: LinearLayout) {
        val dif = texto("", 13f, suave).apply { setPadding(dp(16), 0, dp(16), dp(14)) }
        c.addView(grupo("Mouse",
            linha("Mouse do gatinho", "Disponível no Android 14+. Ligado: a patinha segue o mouse e o clique, o arrastar e a rodinha são refeitos como toques. " +
                "Desligado: o mouse funciona normal nos apps e a patinha do mouse fica parada.",
                chave(prefs.getBoolean(CatService.LER_MOUSE, false), Build.VERSION.SDK_INT >= 34) { prefs.edit().putBoolean(CatService.LER_MOUSE, it).apply() }),
            dif))
        val difTec = texto("", 13f, suave).apply { setPadding(dp(16), 0, dp(16), dp(14)) }
        c.addView(grupo("Teclado",
            linha("Teclado físico", "USB-OTG ou Bluetooth. A patinha aperta a tecla em qualquer app ou jogo."), difTec))
        val atualizar = object : Runnable {
            override fun run() {
                dif.text = "Eventos de mouse recebidos: ${CatService.mouseRecebidos}" +
                    if (prefs.getBoolean(CatService.LER_MOUSE, false) && CatService.mouseRecebidos == 0) "  (mexa o mouse; se continuar 0, veja o LEIA-ME)" else ""
                difTec.text = "Teclas recebidas: ${CatService.teclasRecebidas}"
                handler.postDelayed(this, 500)
            }
        }
        atualizador = atualizar; atualizar.run()
    }

    private fun paginaDiscord(c: LinearLayout) {
        if (!DiscordBridge.suportado(this)) {
            c.addView(grupo(null, linha("Integração com o Discord indisponível", DiscordBridge.erro.ifEmpty { "Motivo desconhecido." })))
            c.addView(grupo("Detalhes", texto(DiscordBridge.diagnostico(this), 13f, suave).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }))
            return
        }
        val conta = DiscordBridge.temConta(this)
        val estado = texto("", 14f, suave).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        c.addView(grupo("Conta do Discord",
            linha(if (conta) "● Conta conectada" else "○ Nenhuma conta conectada",
                "Mostra \"Jogando ${DiscordBridge.NOME_JOGO}\" no seu perfil enquanto o gatinho ou este app estiverem abertos.",
                if (conta) botao("Desconectar") { DiscordBridge.desconectar(this); mostrarPagina(4) }
                else botao("Conectar") { DiscordBridge.conectarConta(this) }),
            estado))
        if (conta) {
            c.addView(grupo("Presença", linha("Mostrar no meu perfil", "Jogando ${DiscordBridge.NOME_JOGO}",
                chave(DiscordBridge.presencaLigada(this)) { DiscordBridge.definirPresenca(this, it) })))
        }
        c.addView(grupo("Como conectar", linha("Passo a passo",
            "1. Precisa de internet e do Discord (ou do navegador) neste celular.\n" +
            "2. Toque em Conectar, entre na sua conta e toque em Autorizar.\n" +
            "3. Volte ao BongoCat. Com o gatinho (ou este app) aberto e o Discord aberto, o perfil mostra \"Jogando ${DiscordBridge.NOME_JOGO}\".")))
        val atualizar = object : Runnable {
            override fun run() {
                estado.text = DiscordBridge.estado + if (DiscordBridge.erro.isNotEmpty()) "\n⚠ ${DiscordBridge.erro}" else ""
                handler.postDelayed(this, 500)
            }
        }
        atualizador = atualizar; atualizar.run()
    }

    private fun paginaSistema(c: LinearLayout) {
        val estado = texto("", 14f, suave).apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        c.addView(grupo("Abertura e acessibilidade",
            linha(if (servicoLigado()) "● Serviço ligado" else "○ Serviço desligado", "O gatinho só aparece com o serviço de acessibilidade ligado."),
            linha("Ativar o gatinho", "Abre Acessibilidade → BongoCat.", botao("Abrir") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }),
            linha("Configurações restritas", "Android 13+: se o botão de ativar estiver bloqueado, abra e permita pelos três pontinhos.",
                botao("Abrir") { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) })))
        c.addView(grupo("Registro", estado))
        estado.text = prefs.getString(CatService.STATUS, "Sem informação ainda: ligue o gatinho.") ?: ""
    }

    private fun paginaSobre(c: LinearLayout) {
        c.addView(grupo(null,
            linha("BongoCat para Android", "Versão 1.0"),
            linha("Arte e comportamento", "Baseado no BongoCat (ayangweb/BongoCat). Gato preto e mesa cinza."),
            linha("Privacidade", "A internet só é usada se você conectar o Discord. Teclas e mouse nunca são gravados nem enviados.")))
    }
}
