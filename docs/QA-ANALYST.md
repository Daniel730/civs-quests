# QA analyst do servidor

Compara o que o jogador tentou fazer com o que o servidor fez, para achar problemas que o log de erros não mostra.

1. **Gravador** (`dev.daniel730.rpgserver.qa`): escreve `plugins/RPGServer/qa/AAAA-MM-DD.jsonl` (dia em UTC), uma linha
   por acontecimento. Só observa. Desliga-se com `qa-journal.enabled: false`.
2. **Leitor** (`scripts/qa/qa_analyst.py`): junta o diário e o log do servidor em sessões e aponta sinais.
   `python3 qa_analyst.py --since 2026-12-23T20:00`. Só lê, e pode correr na máquina de produção.
3. **Analista**: um Claude lê o relatório, decide o que é problema de verdade e anota em `qa/achados.md`, na pasta do projeto.

## Perguntar ao jogador

`scripts/qa/qa_questions.py` faz o Taverneiro perguntar em 🐛・bugs, marcando o jogador, se o que o QA viu foi bug.

- `watch` corre por temporizador e põe na fila só sinais fortes: a mesma recusa 3 vezes seguidas, um botão clicado sem
  resposta, sufocar em blocos, erro interno e quedas repetidas. No máximo 2 perguntas por jogador em 24 h, e nunca a mesma
  em 14 dias.
- `ask JOGADOR "texto" --finding N` põe na fila uma pergunta escrita pelo analista; `answers` mostra o que responderam.
- O bot chama `attach()`, envia a fila e guarda as respostas em `~/taverna-qa/perguntas`. Só o jogador marcado usa os
  botões, e responder à mensagem não abre uma issue. Sem conta do Discord ligada, ninguém é marcado.
- O texto é de jogador: sem coordenadas, nada sobre outras pessoas, nada interno.

## Linhas do diário (`k`)

| k | O que é |
| --- | --- |
| `join`, `quit`, `kick`, `death`, `teleport` | entrada, saída (motivo), morte (causa) e viagens |
| `cmd` | comando; `unknown` = não existe, `refused` = um plugin recusou |
| `told` | texto que o jogador leu: `chat`, `title`, `subtitle`, `bar` ou `notice`; `more` = repetições omitidas |
| `chat` | o que ele escreveu |
| `menu`, `click`, `menu-close` | telas de plugins e o que clicou nelas |
| `refused` | quebrar, colocar ou usar um bloco e ser impedido |
| `talk` | clicou num NPC com nome |
| `minute` | resumo do minuto: lugar, distância, vida, ping e contagens em `did` |
| `lag`, `server-start`, `server-stop` | estado do servidor |

## Privacidade e peso

- Senhas (`/login`, `/register`...) e mensagens privadas nunca são gravadas; IPs são apagados. Comando recusado perde os
  argumentos, porque antes do login pode ser uma senha digitada errado.
- O diário fala do que cada pessoa faz: não vai para o Git, para issues públicas nem para canais que os jogadores vejam. A única
  exceção é a pergunta ao próprio jogador, acima.
- Gravação a cada 20 s, fora da thread principal; no máximo 20 MB por dia e 45 dias guardados.
