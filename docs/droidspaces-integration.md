# Droidspaces no AntiGem

O cartão **Configurações → Servidores → Droidspaces containers** lista os containers registrados e indica quais estão em execução. É necessário o build com bridge Linux (chroot) e acesso root ao telefone. O caminho esperado para o CLI é `/data/local/Droidspaces/bin/droidspaces`.

## Conectar

1. Atualize a lista. Para um container parado, **Start** usa a configuração existente no Droidspaces. **Start with host network** inicia com `--net=host` e salva essa configuração.
2. A opção de compartilhar X11 acrescenta o diretório de sockets do AntiGem aos binds salvos pelo Droidspaces. O agente de modelos locais fica indisponível neste runtime, pois exige acesso seguro aos arquivos privados do app. Ela não remove binds anteriores. Para um container já em execução sem esses binds, pare-o no Droidspaces e inicie-o pelo cartão para habilitá-los.
3. Toque em **Conectar**, confira o usuário Linux e confirme. O bridge e o terminal passam a executar no container. O usuário padrão é descoberto em `/etc/passwd`; se só houver root, ele será mostrado com um aviso. Root em um container privilegiado pode acessar o Android.
4. Reinicie o servidor do AntiGem quando solicitado. Para voltar ao ambiente anterior, altere o ambiente em Servidores. O container permanece sob controle do Droidspaces.

O botão **Terminal** abre uma sessão em qualquer container em execução, inclusive com NAT, sem mudar o runtime ativo. Sessões com diretório ou comando inicial usam o utilitário script (pacote util-linux) do container para criar um PTY. Em NAT e nas demais redes isoladas, o AntiGem encaminha suas portas locais ao loopback do container pelo CLI do Droidspaces. O túnel usa Bash com /dev/tcp e cat no container. O aplicativo precisa estar em execução para manter o encaminhamento. A integração preserva a rede de um container já em execução. Não é possível usar o gerenciador de rootfs do AntiGem para excluir ou desmontar um container do Droidspaces.

No login do Codex pelo navegador, o AntiGem encaminha temporariamente a porta de retorno OAuth do Android ao loopback do container. O encaminhamento é encerrado quando o login termina ou é cancelado. Se a porta estiver ocupada, o app oferece o fluxo de código de dispositivo.

## Comandos úteis

```sh
su -c '/data/local/Droidspaces/bin/droidspaces show --json'
su -c '/data/local/Droidspaces/bin/droidspaces --name=Ubuntu-Test info --json'
```

A descoberta e a execução usam o CLI do Droidspaces. A integração não instala Docker nem altera cgroups ou o kernel. O encaminhamento usa até 24 conexões simultâneas. Cada conexão abre uma sessão do CLI como o usuário Linux escolhido.
