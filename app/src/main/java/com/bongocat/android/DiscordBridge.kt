package com.bongocat.android

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Integração com o Discord Social SDK: login da conta + "Jogando Bongo Cat Mobile" no perfil (Rich Presence).
 * Para gastar o mínimo de RAM/CPU, o cliente do Discord só existe enquanto o app OU o gatinho estão abertos
 * e a conta está conectada; fora disso ele é destruído e nada fica rodando.
 */
object DiscordBridge {
    const val APP_ID = 1581358631881015386L
    const val NOME_JOGO = "Bongo Cat Mobile"        // o que aparece em "Jogando ..."
    private const val IMAGEM = "bongocat"            // nome do "Art Asset" no Discord Developer Portal (opcional)
    private const val TAG = "BongoDiscord"
    private const val ARQ = "discord_ajustes"
    private const val K_ACESSO = "acesso"
    private const val K_RENOVACAO = "renovacao"
    private const val K_EXPIRA = "expira_em_ms"
    private const val K_PRESENCA = "presenca"
    private const val UM_DIA_MS = 24L * 60 * 60 * 1000

    // Tipos de evento vindos do C++ (iguais ao enum Evento em bongodiscord.cpp)
    private const val EV_STATUS = 1
    private const val EV_TOKEN = 2
    private const val EV_FALHA = 3
    private const val EV_PRESENCA = 4
    private const val EV_TOKEN_EXPIRANDO = 5

    @Volatile var estado = "Desconectado"      // texto mostrado na tela do app
    @Volatile var erro = ""

    private lateinit var app: Context
    private val handler = Handler(Looper.getMainLooper())
    private val donos = HashSet<String>()       // quem está usando agora: "app" (tela) e/ou "servico" (gatinho)
    private var cargaFeita = false
    private var cargaOk = false
    private var clienteAtivo = false
    private var pronto = false                  // Discord "Ready": já pode enviar a presença
    private var conectandoToken = false
    private var autenticando = false            // login no navegador em andamento
    private var inicioMs = 0L
    private var renovouNestaSessao = false
    private val tentarDeNovo = Runnable { reavaliar() }

    // ---------- Native (bongodiscord.cpp) ----------
    @JvmStatic external fun nativeStart(appId: Long): Boolean
    @JvmStatic external fun nativeStop()
    @JvmStatic external fun nativeRunCallbacks()
    @JvmStatic external fun nativeAuthorize()
    @JvmStatic external fun nativeRefresh(renovacao: String)
    @JvmStatic external fun nativeConnect(acesso: String)
    @JvmStatic external fun nativeSetPresence(nome: String, detalhes: String, estado: String, inicioMs: Long, imagem: String, textoImagem: String)
    @JvmStatic external fun nativeClearPresence()

    // O SDK pede uma Activity "motor"; sem tela aberta (só o gatinho) usamos uma que apenas devolve o contexto do app
    private class AtividadeMotor(private val ctx: Context) : Activity() {
        override fun getApplicationContext(): Context = ctx
    }

    private fun prefs(): SharedPreferences = app.getSharedPreferences(ARQ, Context.MODE_PRIVATE)

    // A classe do SDK é chamada pelo nome (reflexão): o Kotlin compila mesmo que o IDE/Gradle não coloque o JAR no classpath
    // de compilação, e em tempo de execução usamos a API real: DiscordSocialSdkInit.setEngineActivity(Activity).
    private const val CLASSE_INIT = "com.discord.socialsdk.DiscordSocialSdkInit"

    private fun definirMotor(a: Activity) {
        try {
            Class.forName(CLASSE_INIT).getMethod("setEngineActivity", Activity::class.java).invoke(null, a)
        } catch (t: Throwable) {
            Log.e(TAG, "motor", t)
            erro = "Discord SDK: ${t.javaClass.simpleName}"
        }
    }

    /** As classes Java do SDK (e do WebRTC, que a biblioteca nativa usa) precisam estar dentro do APK. */
    private fun classesDoSdkNoApk(): Boolean = try {
        Class.forName(CLASSE_INIT); Class.forName("org.webrtc.ContextUtils"); true
    } catch (t: Throwable) { false }

    private fun carregar(): Boolean {
        if (cargaFeita) return cargaOk
        cargaFeita = true
        if (!classesDoSdkNoApk()) {      // sem elas, carregar a biblioteca nativa derrubaria o app: avisa em vez disso
            val ponteNativa = try { java.io.File(app.applicationInfo.nativeLibraryDir, "libbongodiscord.so").exists() } catch (_: Throwable) { false }
            val faltando = mutableListOf("as classes Java do SDK (app/libs/*.jar)")
            if (!ponteNativa) faltando += "a ponte nativa libbongodiscord.so (precisa de NDK/CMake)"
            erro = "Este APK foi gerado sem " + faltando.joinToString(" e sem ") +
                ". IDEs de celular costumam ignorar essas partes: gere o APK pelo GitHub Actions ou pelo Android Studio no PC."
            cargaOk = false
            return false
        }
        cargaOk = try {
            System.loadLibrary("discord_partner_sdk")
            System.loadLibrary("bongodiscord")
            true
        } catch (t: Throwable) {
            erro = if (t is UnsatisfiedLinkError && (t.message ?: "").contains("bongodiscord"))
                "Este APK foi gerado sem a ponte nativa libbongodiscord.so (precisa de NDK/CMake). Gere o APK pelo GitHub Actions ou pelo Android Studio no PC."
            else "Não consegui carregar a biblioteca nativa do Discord: ${t.javaClass.simpleName}: ${t.message}"
            Log.e(TAG, "carga", t)
            false
        }
        return cargaOk
    }

    /** Texto de diagnóstico: processador do celular e quais bibliotecas nativas realmente foram para dentro do app. */
    fun diagnostico(ctx: Context): String {
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val libs = try {
            java.io.File(ctx.applicationInfo.nativeLibraryDir).list()?.filter { it.endsWith(".so") }?.sorted()?.joinToString(", ")
        } catch (_: Throwable) { null }
        return "Processador (ABI): $abis\nBibliotecas nativas no app: ${if (libs.isNullOrEmpty()) "nenhuma" else libs}\n" +
            "Esperado: libbongodiscord.so e libdiscord_partner_sdk.so"
    }

    // ---------- API para o resto do app ----------
    fun suportado(ctx: Context): Boolean { app = ctx.applicationContext; return carregar() }
    fun temConta(ctx: Context): Boolean { app = ctx.applicationContext; return !prefs().getString(K_ACESSO, "").isNullOrEmpty() }
    fun presencaLigada(ctx: Context): Boolean { app = ctx.applicationContext; return prefs().getBoolean(K_PRESENCA, true) }

    fun definirPresenca(ctx: Context, ligada: Boolean) {
        app = ctx.applicationContext
        prefs().edit().putBoolean(K_PRESENCA, ligada).apply()
        reavaliar()
    }

    /** Marca que o app (tela) ou o gatinho (serviço) estão abertos; abre/fecha o cliente conforme precisar. */
    fun adquirir(ctx: Context, dono: String) { app = ctx.applicationContext; donos.add(dono); reavaliar() }
    fun liberar(dono: String) { donos.remove(dono); if (::app.isInitialized) reavaliar() }

    /** O modelo do gatinho mudou: atualiza o texto da presença. */
    fun modeloMudou() { if (pronto) enviarPresenca() }

    /** Abre o login do Discord (navegador ou app do Discord). Chame a partir da tela. */
    fun conectarConta(activity: Activity) {
        app = activity.applicationContext
        if (!carregar()) return
        erro = ""
        definirMotor(activity)                   // o login precisa de uma Activity real
        autenticando = true
        if (!iniciarCliente()) { autenticando = false; return }
        estado = "Abrindo o login do Discord…"
        handler.removeCallbacks(fimDoTempoLogin)
        handler.postDelayed(fimDoTempoLogin, 3 * 60 * 1000L)
        try { nativeAuthorize() } catch (t: Throwable) { falhar("login: ${t.message}") }
    }

    fun desconectar(ctx: Context) {
        app = ctx.applicationContext
        prefs().edit().remove(K_ACESSO).remove(K_RENOVACAO).remove(K_EXPIRA).apply()
        autenticando = false
        pararCliente()
        estado = "Desconectado"
        erro = ""
    }

    // ---------- Ciclo do cliente ----------
    private val fimDoTempoLogin = Runnable {
        if (autenticando) { autenticando = false; estado = "Login não concluído"; voltarMotorSemTela(); reavaliar() }
    }

    private val bomba = object : Runnable {   // entrega os retornos do SDK (a cada 250 ms, só com o cliente ativo)
        override fun run() {
            if (!clienteAtivo) return
            try { nativeRunCallbacks() } catch (t: Throwable) { Log.e(TAG, "callbacks", t) }
            handler.postDelayed(this, 250)
        }
    }

    private fun iniciarCliente(): Boolean {
        if (clienteAtivo) return true
        if (!carregar()) return false
        if (!autenticando) definirMotor(AtividadeMotor(app))
        val ok = try { nativeStart(APP_ID) } catch (t: Throwable) { Log.e(TAG, "start", t); false }
        if (!ok) { erro = "Não consegui iniciar o Discord"; return false }
        clienteAtivo = true
        inicioMs = System.currentTimeMillis()
        handler.post(bomba)
        return true
    }

    private fun pararCliente() {
        handler.removeCallbacks(bomba)
        handler.removeCallbacks(tentarDeNovo)
        if (clienteAtivo) { try { nativeStop() } catch (t: Throwable) { Log.e(TAG, "stop", t) } }
        clienteAtivo = false; pronto = false; conectandoToken = false
        if (!autenticando) estado = if (temConta(app)) "Conectado (em espera)" else "Desconectado"
    }

    private fun reavaliar() {
        if (!::app.isInitialized) return
        val quer = donos.isNotEmpty() && temConta(app) && presencaLigada(app)
        if (quer) {
            if (iniciarCliente()) conectarComToken()
        } else if (!autenticando) {
            pararCliente()
        }
    }

    private fun conectarComToken() {
        if (conectandoToken) return
        conectandoToken = true
        val p = prefs()
        val acesso = p.getString(K_ACESSO, "") ?: ""
        val renovacao = p.getString(K_RENOVACAO, "") ?: ""
        val perto = p.getLong(K_EXPIRA, 0L) - System.currentTimeMillis() < UM_DIA_MS
        estado = "Conectando ao Discord…"
        try {
            if (renovacao.isNotEmpty() && perto) nativeRefresh(renovacao) else nativeConnect(acesso)
        } catch (t: Throwable) { falhar("conexão: ${t.message}") }
    }

    private fun voltarMotorSemTela() { if (::app.isInitialized) definirMotor(AtividadeMotor(app)) }

    private fun falhar(msg: String) {
        erro = msg; estado = "Falha ao conectar"
        autenticando = false; conectandoToken = false
        voltarMotorSemTela()
    }

    private fun enviarPresenca() {
        if (!clienteAtivo || !pronto) return
        val modelo = app.getSharedPreferences(CatService.ARQUIVO, Context.MODE_PRIVATE).getString(CatService.MODELO, "standard")
        val estadoTexto = if (modelo == "keyboard") "Teclado e setas" else "Mouse e teclado"
        try { nativeSetPresence(NOME_JOGO, "Com o gatinho na tela", estadoTexto, inicioMs, IMAGEM, NOME_JOGO) }
        catch (t: Throwable) { Log.e(TAG, "presença", t) }
    }

    private fun textoStatus(n: Long) = when (n.toInt()) {
        0 -> "Desconectado"; 1 -> "Conectando…"; 2 -> "Conectado, entrando…"; 3 -> "Conectado ao Discord"
        4 -> "Reconectando…"; 5 -> "Desconectando…"; else -> "Aguardando a rede…"
    }

    /** Chamado pelo C++ (sempre na thread principal, dentro de nativeRunCallbacks). */
    @JvmStatic
    fun onEvento(tipo: Int, a: String, b: String, n: Long) {
        when (tipo) {
            EV_STATUS -> {
                estado = textoStatus(n)
                if (b.isNotEmpty()) erro = b
                pronto = n.toInt() == 3
                if (pronto) { erro = ""; enviarPresenca() }
                if (n.toInt() == 0) {
                    conectandoToken = false
                    val renovacao = prefs().getString(K_RENOVACAO, "") ?: ""
                    if (b.isNotEmpty() && !renovouNestaSessao && renovacao.isNotEmpty() && clienteAtivo) {   // token recusado: renova uma vez
                        renovouNestaSessao = true; conectandoToken = true
                        try { nativeRefresh(renovacao) } catch (_: Throwable) { conectandoToken = false }
                    }
                }
                if (pronto) renovouNestaSessao = false
            }
            EV_TOKEN -> {
                prefs().edit().putString(K_ACESSO, a).putString(K_RENOVACAO, b)
                    .putLong(K_EXPIRA, System.currentTimeMillis() + n * 1000L).apply()
                autenticando = false
                handler.removeCallbacks(fimDoTempoLogin)
                voltarMotorSemTela()
                conectandoToken = true
                estado = "Conectando ao Discord…"
                try { nativeConnect(a) } catch (t: Throwable) { falhar("conexão: ${t.message}") }
            }
            EV_FALHA -> {
                handler.removeCallbacks(fimDoTempoLogin)
                falhar("$b: $a")
                if (b == "refresh") prefs().edit().remove(K_ACESSO).remove(K_RENOVACAO).remove(K_EXPIRA).apply()  // conta revogada: pede novo login
                handler.removeCallbacks(tentarDeNovo)
                handler.postDelayed(tentarDeNovo, 60_000L)    // tenta de novo em 1 minuto (se ainda fizer sentido)
            }
            EV_PRESENCA -> if (a != "ok") erro = "presença: $a" else erro = ""
            EV_TOKEN_EXPIRANDO -> {
                val renovacao = prefs().getString(K_RENOVACAO, "") ?: ""
                if (renovacao.isNotEmpty()) { conectandoToken = true; try { nativeRefresh(renovacao) } catch (_: Throwable) { } }
            }
        }
    }
}
