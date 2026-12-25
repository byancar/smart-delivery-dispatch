# ADR 0003 — Despacho transacional no perfil demo

[English](0003-demo-dispatch.en.md)

## Contexto

A Etapa 1 precisa distribuir uma oferta e recuperar o fluxo após reinício. A posição geográfica e o processamento paralelo serão introduzidos em etapas posteriores.

## Decisão

Gravar o próximo prazo em PostgreSQL e usar um worker do perfil `demo` para processar uma entrega elegível por transação. O seletor inicial usa ordenação por UUID e escolhe o primeiro entregador online com veículo adequado e sem entrega ativa. Cada aceite bloqueia entrega, entregador e oferta nessa ordem e verifica o relógio do banco na atualização.

A credencial do operador vem do ambiente. A credencial de cada entregador é gerada por quem o cadastra e vinculada ao ID no servidor por um hash. O hash do comando e a resposta idempotente ficam na mesma transação que as alterações de negócio.

## Alternativa

Um agendador mantido em memória simplificaria o disparo, mas precisaria reconstruir todos os prazos a partir do banco na partida. Selecionar candidato durante a criação acoplaria o despacho ao pedido e deixaria sem avanço inicial um pedido criado com todos os entregadores offline.

## Consequência

Entrega, oferta, prazo, histórico, resposta e outbox sobrevivem ao reinício. O perfil processa uma oferta por rodada. Um pedido sem candidatos fica em busca e é reavaliado em cinco segundos. O limite global de busca e a classificação geográfica pertencem às próximas etapas. A API do perfil Compose é publicada em loopback.
