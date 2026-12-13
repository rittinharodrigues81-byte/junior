// Ponte JNI mínima entre o app (Kotlin) e o Discord Social SDK (C++): login OAuth2, conexão e Rich Presence.
// Tudo roda na thread principal; os retornos do SDK chegam por discordpp::RunCallbacks() (chamado pelo Kotlin).
#include <jni.h>

#include <memory>
#include <string>

#include "discordpp.h"

namespace {

JavaVM* g_vm = nullptr;
jclass g_classe = nullptr;       // com.bongocat.android.DiscordBridge (referência global)
jmethodID g_evento = nullptr;    // static void onEvento(int, String, String, long)

std::unique_ptr<discordpp::Client> g_client;
uint64_t g_appId = 0;
std::string g_verificador;       // "code verifier" do login em andamento

// Tipos de evento enviados ao Kotlin (mantenha igual ao DiscordBridge.kt)
enum Evento { STATUS = 1, TOKEN = 2, FALHA = 3, PRESENCA = 4, TOKEN_EXPIRANDO = 5 };

// Deixa só ASCII para o NewStringUTF nunca receber UTF-8 inválido
std::string limpar(const std::string& s) {
    std::string r;
    r.reserve(s.size());
    for (unsigned char c : s) r.push_back(c < 0x80 ? static_cast<char>(c) : '?');
    return r;
}

void emitir(int tipo, const std::string& a, const std::string& b, long long n) {
    if (!g_vm || !g_classe || !g_evento) return;
    JNIEnv* env = nullptr;
    bool anexou = false;
    if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        anexou = true;
    }
    jstring ja = env->NewStringUTF(limpar(a).c_str());
    jstring jb = env->NewStringUTF(limpar(b).c_str());
    env->CallStaticVoidMethod(g_classe, g_evento, static_cast<jint>(tipo), ja, jb, static_cast<jlong>(n));
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(ja);
    env->DeleteLocalRef(jb);
    if (anexou) g_vm->DetachCurrentThread();
}

std::string texto(JNIEnv* env, jstring s) {
    if (!s) return std::string();
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

// Resposta comum de GetToken / RefreshToken
void aoReceberToken(const char* fase, discordpp::ClientResult r, std::string acesso, std::string renovacao, int32_t expiraEm) {
    if (!r.Successful()) {
        emitir(FALHA, r.Error(), fase, 0);
        return;
    }
    emitir(TOKEN, acesso, renovacao, expiraEm);
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass c = env->FindClass("com/bongocat/android/DiscordBridge");
    if (!c) return JNI_ERR;
    g_classe = static_cast<jclass>(env->NewGlobalRef(c));
    g_evento = env->GetStaticMethodID(g_classe, "onEvento", "(ILjava/lang/String;Ljava/lang/String;J)V");
    if (!g_evento) return JNI_ERR;
    return JNI_VERSION_1_6;
}

// Cria o cliente (só quando a integração é usada, para gastar o mínimo de memória)
extern "C" JNIEXPORT jboolean JNICALL Java_com_bongocat_android_DiscordBridge_nativeStart(JNIEnv*, jclass, jlong appId) {
    if (g_client) return JNI_TRUE;
    g_appId = static_cast<uint64_t>(appId);
    g_client = std::make_unique<discordpp::Client>();
    g_client->SetApplicationId(g_appId);
    g_client->SetStatusChangedCallback([](discordpp::Client::Status status, discordpp::Client::Error error, int32_t detalhe) {
        std::string erro;
        if (error != discordpp::Client::Error::None) {
            erro = discordpp::Client::ErrorToString(error) + " (" + std::to_string(detalhe) + ")";
        }
        emitir(STATUS, "", erro, static_cast<int>(status));
    });
    g_client->SetTokenExpirationCallback([]() { emitir(TOKEN_EXPIRANDO, "", "", 0); });
    return JNI_TRUE;
}

// Destroi o cliente e libera a memória
extern "C" JNIEXPORT void JNICALL Java_com_bongocat_android_DiscordBridge_nativeStop(JNIEnv*, jclass) {
    g_client.reset();
    g_verificador.clear();
}

extern "C" JNIEXPORT void JNICALL Java_com_bongocat_android_DiscordBridge_nativeRunCallbacks(JNIEnv*, jclass) {
    discordpp::RunCallbacks();
}

// Abre o login do Discord (navegador/app) e, ao voltar, troca o código por um token
extern "C" JNIEXPORT void JNICALL Java_com_bongocat_android_DiscordBridge_nativeAuthorize(JNIEnv*, jclass) {
    if (!g_client) return;
    auto verificador = g_client->CreateAuthorizationCodeVerifier();
    g_verificador = verificador.Verifier();

    discordpp::AuthorizationArgs args{};
    args.SetClientId(g_appId);
    args.SetScopes(discordpp::Client::GetDefaultPresenceScopes());   // só o necessário para a presença
    args.SetCodeChallenge(verificador.Challenge());

    g_client->Authorize(args, [](discordpp::ClientResult r, std::string codigo, std::string redirecionamento) {
        if (!r.Successful()) {
            emitir(FALHA, r.Error(), "auth", 0);
            return;
        }
        if (!g_client) return;
        g_client->GetToken(g_appId, codigo, g_verificador, redirecionamento,
                           [](discordpp::ClientResult r2, std::string acesso, std::string renovacao,
                              discordpp::AuthorizationTokenType, int32_t expiraEm, std::string) {
                               aoReceberToken("token", r2, acesso, renovacao, expiraEm);
                           });
    });
}

extern "C" JNIEXPORT void JNICALL Java_com_bongocat_android_DiscordBridge_nativeRefresh(JNIEnv* env, jclass, jstring renovacao) {
    if (!g_client) return;
    g_client->RefreshToken(g_appId, texto(env, renovacao),
                           [](discordpp::ClientResult r, std::string acesso, std::string renovacao2,
                              discordpp::AuthorizationTokenType, int32_t expiraEm, std::string) {
                               aoReceberToken("refresh", r, acesso, renovacao2, expiraEm);
                           });
}

// Entrega o token ao SDK e conecta
extern "C" JNIEXPORT void JNICALL Java_com_bongocat_android_DiscordBridge_nativeConnect(JNIEnv* env, jclass, jstring acesso) {
    if (!g_client) return;
    g_client->UpdateToken(discordpp::AuthorizationTokenType::Bearer, texto(env, acesso), [](discordpp::ClientResult r) {
        if (!g_client) return;
        if (r.Successful()) {
            g_client->Connect();
        } else {
            emitir(FALHA, r.Error(), "update", 0);
        }
    });
}

// "Jogando <nome>" no perfil
extern "C" JNIEXPORT void JNICALL Java_com_bongocat_android_DiscordBridge_nativeSetPresence(
    JNIEnv* env, jclass, jstring nome, jstring detalhes, jstring estado, jlong inicioMs, jstring imagem, jstring textoImagem) {
    if (!g_client) return;
    discordpp::Activity atividade;
    atividade.SetType(discordpp::ActivityTypes::Playing);
    atividade.SetName(texto(env, nome));
    atividade.SetDetails(texto(env, detalhes));
    atividade.SetState(texto(env, estado));

    discordpp::ActivityTimestamps tempo;
    tempo.SetStart(static_cast<uint64_t>(inicioMs));
    atividade.SetTimestamps(tempo);

    const std::string chave = texto(env, imagem);
    if (!chave.empty()) {
        discordpp::ActivityAssets imagens;
        imagens.SetLargeImage(chave);
        imagens.SetLargeText(texto(env, textoImagem));
        atividade.SetAssets(imagens);
    }
    g_client->UpdateRichPresence(atividade, [](discordpp::ClientResult r) {
        emitir(PRESENCA, r.Successful() ? "ok" : r.Error(), "", 0);
    });
}

extern "C" JNIEXPORT void JNICALL Java_com_bongocat_android_DiscordBridge_nativeClearPresence(JNIEnv*, jclass) {
    if (g_client) g_client->ClearRichPresence();
}
