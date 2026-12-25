# Demonstração transacional

[English](demo.en.md)

Use o perfil `demo` com o Compose em loopback. O roteiro cria um entregador e um pedido fictícios e confirma a retirada e a entrega. Com `--restart`, também reinicia apenas o backend antes de repetir a conclusão com a mesma chave. Execute em um ambiente local de demonstração com um entregador de bicicleta por vez.

## Bash no Ubuntu

Na raiz do repositório, com Docker, Make, Python 3 e OpenSSL disponíveis:

```bash
export SPRING_PROFILES_ACTIVE=demo
export DEMO_OPERATOR_TOKEN="$(openssl rand -hex 32)"
make up
python3 scripts/demo.py --restart
make down
```

Use `--port 18080` se você tiver configurado `APP_PORT=18080`. Gere a credencial uma vez por sessão e conserve a mesma enquanto o backend e o roteiro estiverem em uso. O Compose restringe as portas publicadas a `127.0.0.1`.

## PowerShell no Windows 11

Com Docker no Ubuntu, use o comando abaixo e execute o bloco Bash no WSL. `ubuntu` é um atalho opcional no PATH do usuário.

```powershell
Set-Location C:\projeto\smart-delivery-dispatch
wsl.exe -d Ubuntu
```

Com Docker Compose e Python disponíveis diretamente no Windows:

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
$env:SPRING_PROFILES_ACTIVE = 'demo'
$env:DEMO_OPERATOR_TOKEN = ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N'))
docker compose up -d --build --wait
py -3 scripts/demo.py --restart
docker compose down
```

## API e diagnóstico

- O contrato OpenAPI está em `http://127.0.0.1:8088/v3/api-docs`. As operações de negócio usam o prefixo `/api/v1`.
- Use `Authorization: Bearer <token>`. A credencial do operador cadastra entregadores, cria pedidos, cancela e consulta entregas. O cadastro recebe `vehicle` e um `token` aleatório escolhido pelo operador. Use esse token para disponibilidade, consulta de ofertas, aceite, recusa, desistência, retirada e conclusão. O entregador só consulta suas próprias ofertas e entregas atribuídas a ele.
- Use `Idempotency-Key` nos comandos. Uma chave tem escopo de ator e operação. Uma repetição devolve o status e o corpo gravados. Reutilizar a chave para outro corpo ou recurso devolve HTTP 409. Uma oferta vencida devolve 410.
- Sem oferta, confira a saúde da API, a disponibilidade do entregador e a compatibilidade de veículo. Um pedido existente conserva o mesmo ID. Crie um novo `orderId` para cada demonstração.
- O protótipo mobile mantém sua própria simulação. Rode o roteiro no terminal para acompanhar o estado persistido. O teste de integração confere o histórico e a outbox no PostgreSQL após o reinício.
