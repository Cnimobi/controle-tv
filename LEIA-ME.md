# Controle TV
O Claude manda comandos a um servidor no Supabase, e o app na TV executa.

## 1. Servidor (Supabase)
1. Aplique `supabase/migrations/20261218000000_controle_tv.sql`.
2. Em Edge Functions > Secrets, crie `TV_MCP_KEY` com 40 ou mais letras e números aleatórios (sem símbolos).
3. Publique a função `tv` com a verificação de JWT desligada. O servidor faz a própria verificação por chave.

Endereço do servidor: `https://SEU-PROJETO.supabase.co/functions/v1/tv`

## 2. APK (GitHub)
1. Crie um repositório público com estes arquivos, incluindo a pasta `.github`. Não coloque a TV_MCP_KEY nele.
2. Confira o `SERVER_URL` em `.github/workflows/apk.yml`: ele é o endereço do servidor.
3. Em Actions > Gerar APK, toque em Run workflow.
4. No Downloader, digite `github.com/USUARIO/REPOSITORIO/releases/latest/download/controle-tv.apk`.

Cada APK novo tem outra assinatura: para atualizar, desinstale o antigo e pareie de novo.

## 3. TV
1. Abra o Controle TV, toque em Abrir Acessibilidade e ative o Controle TV.
2. Volte ao app e veja o código de 8 caracteres.

Se o Android disser "configuração restrita", procure em Apps > Controle TV a opção de permitir configurações restritas. Nem toda TV mostra essa opção; sem ela, é preciso instalar por ADB.

## 4. Claude
1. Em claude.ai > conectores, adicione um conector personalizado: `https://SEU-PROJETO.supabase.co/functions/v1/tv/mcp/SUA_TV_MCP_KEY`
2. Diga: "pareie a TV com o código ...".

## Segurança
Quem tiver o endereço com a chave controla e vê a tela da TV. Não compartilhe. Para cortar o acesso, troque a TV_MCP_KEY ou desative a Acessibilidade. A imagem da tela passa pelo servidor e é apagada após a resposta (sobras, no próximo comando após 5 minutos).
O app não digita em campos marcados como senha.
