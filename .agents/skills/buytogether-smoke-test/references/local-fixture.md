# Изолированный запуск в Windows

Из корня BuyTogether собери JAR командой из `AGENTS.md`. Подготовь браузерный скрипт и два сервиса в PowerShell. Mailpit принимает тестовые письма локально.

```powershell
npm.cmd --cache build/npm-cache --prefix build/buytogether-smoke install --no-audit --no-fund --save-exact playwright-core@1.56.1
docker compose --profile dev-mail up -d mailpit
$smokeDb = docker run --rm -d -p '127.0.0.1::5432' -e POSTGRES_DB=buytogether -e POSTGRES_USER=buytogether -e POSTGRES_PASSWORD=buytogether postgres:16
$smokePgPort = (docker port $smokeDb 5432/tcp).Trim().Split(':')[-1]
docker exec $smokeDb pg_isready -U buytogether -d buytogether
```

Дождись `accepting connections`. Запусти отдельный экземпляр приложения из каталога сборки, чтобы его лог не смешивался с логом основного экземпляра:

```powershell
$smokeJar = (Resolve-Path 'build/libs/buytogether-0.1.0-SNAPSHOT.jar').Path
New-Item -ItemType Directory -Force 'build/buytogether-smoke/run' | Out-Null
Push-Location 'build/buytogether-smoke/run'
try {
  java -jar $smokeJar --spring.profiles.active=postgres --server.port=18080 `
    "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${smokePgPort}/buytogether" `
    --spring.datasource.username=buytogether --spring.datasource.password=buytogether `
    --spring.mail.host=127.0.0.1 --spring.mail.port=1025
} finally {
  Pop-Location
  docker stop $smokeDb
}
```

PowerShell использует обратный апостроф для переноса команды. Запусти скрипт из основного каталога проекта в другом окне после сообщения `Started BuyTogetherApplication`. По завершении останови тестовое приложение через Ctrl+C. Блок `finally` останавливает временный контейнер PostgreSQL.

Скрипт использует установленный Chrome. Для другого Chromium-браузера задай `BUYTOGETHER_CHROME_PATH` с путём к его исполняемому файлу.
