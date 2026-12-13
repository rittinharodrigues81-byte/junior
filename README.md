# BongoCat Mobile (gatinho flutuante + Discord)

Gato, teclado e mouse são a arte original do BongoCat (Live2D). A janela flutuante é um serviço de acessibilidade:
fica por cima de jogos e apps, com o app fechado, e se ajusta quando o celular gira.
Novo: **integração com o Discord Social SDK** — mostra "Jogando Bongo Cat Mobile" no perfil.

## Como compilar
- **GitHub:** suba esta pasta (com `.github`) → Actions → "Gerar APK". Use o artefato **bongocat-leve**
  (**bongocat-debug** é reserva). A primeira compilação é mais lenta: o Gradle baixa o NDK/CMake sozinho.
- **Android Studio:** abra a pasta, deixe instalar o NDK/CMake quando pedir e gere o APK (release = leve).

## Discord: o que configurar no Developer Portal (aplicativo 1581358631881015386)
https://discord.com/developers/applications
1. **General Information → Name:** `Bongo Cat Mobile` (é o nome que aparece em "Jogando ...").
2. **OAuth2 → Redirects → Add Redirect:** `discord-1581358631881015386:/authorize/callback` → Save Changes.
3. **OAuth2 → Public Client:** ligue (o app troca o código pelo token sem servidor próprio).
4. **Social SDK** (seção na lateral do portal): ative o Discord Social SDK para o aplicativo, se ainda não estiver ativo.
5. *(Opcional)* **Rich Presence → Art Assets:** envie uma imagem com o nome `bongocat` para aparecer o ícone do gato.
6. Enquanto o app estiver em desenvolvimento, é provável que só você (dono) e membros do **Team** consigam conectar
   outras contas; adicione-as em Teams se o login falhar para elas.
7. No Discord de quem vai usar: Configurações → Privacidade de atividade → ligue "Compartilhar minha atividade".

## Como usar
1. App → Discord → **Conectar**: abre o login do Discord, toque em Autorizar e volte ao BongoCat.
2. Com o gatinho na tela (ou o app aberto), o perfil mostra "Jogando Bongo Cat Mobile" com o tempo de uso.
3. Discord → **Desconectar** apaga a conta do app. A chave "Mostrar no meu perfil" liga/desliga só a presença.
- Memória: o cliente do Discord só existe com a conta conectada e o gatinho/app abertos; senão é destruído.

## Discord SDK e "Unresolved reference 'discord'"
O JAR (`app/libs/discord_partner_sdk.jar`) está correto (classes `com.discord.socialsdk.*`, Java 17). Como alguns IDEs de celular não
colocam esse JAR no classpath do Kotlin, o código chama `DiscordSocialSdkInit.setEngineActivity` por nome (reflexão): o projeto compila
mesmo assim. Se o JAR não for empacotado no APK, a página Discord do app avisa o motivo e o gatinho continua funcionando.
A tarefa `verificarDiscordSdk` (Log do build) avisa se algum arquivo do SDK estiver faltando; o `.gitignore` libera `*.jar`/`*.so`.

## Gatinho
1. App → App e sistema → "Ativar o gatinho" e ligue **BongoCat** em Acessibilidade (Android 13+: antes, "Permitir configurações restritas").
2. Teclado físico: Android 8+. Mouse: Android 14+ com a chave "Mouse do gatinho".
3. Janela do modelo: tamanho, mover (ou Ctrl+Alt+M) e **Modo leve**.

## Observações
- O Discord SDK adiciona cerca de 5 a 6 MB ao APK (bibliotecas arm64 e armv7); o gatinho continua funcionando offline.
- Se o gato aparecer parado, veja a linha "Live2D" na primeira tela do app. Se o Discord falhar, veja a página Discord.
- Não consegui compilar nem rodar aqui (sem Android SDK/NDK nem rede). Se o build ou o login der erro, me mande o texto.
