# Runbook: публикационный конвейер (BE-10)

Заменяет прототипный `publishing-pipeline-prototype.md` для прод-контура.

## Компоненты

| Сервис | Порт (local) | Env |
|---|---|---|
| `posts-scheduler` | 8081 | Postgres, Redis (ShedLock), RabbitMQ |
| `posts-publisher` (`POSTS_PUBLISHER_NETWORK`) | 8082+ | Postgres, Redis (Bucket4j), RabbitMQ, emulator |
| Очереди | — | `publish.<network>`, `actions.<network>` + DLQ |

## Локальный прогон

```bash
make up
cd tests/social-emulator && ./gradlew bootRun &
cd backend
./gradlew :apps:scheduler:bootRun &
POSTS_PUBLISHER_NETWORK=tg POSTS_SOCIAL_EMULATOR_URL=http://localhost:8090 \
  ./gradlew :apps:publisher:bootRun
```

Для изоляции сетей поднимите отдельные процессы publisher с `POSTS_PUBLISHER_NETWORK=vk|ok|max`.

## Метрики (04-devops §6)

| Метрика | Алерт |
|---|---|
| `posts_publication_delay_seconds` (p99) | PublishLatencyHigh > 60 с |
| `posts_publications_total{result}` | PublishErrorRate |
| RabbitMQ queue depth `publish.*` | QueueBacklog |
| `posts_pipeline_dlq_total` / DLQ depth | DLQNotEmpty |
| `posts_scheduler_dispatched_total` / age | SchedulerStalled |
| Resilience4j CB state | CircuitBreakerOpen |
| `posts_ratelimit_throttled_total` | throttling / flood |
| Channel `reauth_required` spike | ChannelReauthSpike |

## Восстановление

1. **Очередь потеряна / RabbitMQ down:** PG — источник истины. После восстановления scheduler заново заберёт `pending`/`failed_retryable` (и reaper вернёт застрявшие `queued`/`in_progress`).
2. **DLQ не пуст:** разбор poison pill; при необходимости вернуть publication в `failed_retryable` с `next_attempt_at=now()`.
3. **Массовый reauth:** токены сети отозваны — чинить OAuth каналов; публикации в `failed_permanent` / `waiting_for_channel`.
4. **Redis down:** лимитер уходит в local fallback (консервативно) + алерт degradation.
5. **Отказ лимитера:** публикация откладывается без инкремента `attempts` и без `wall.get`. Потолок `attempts_exhausted` задаётся `posts.publisher.max-age-after-run-at` (по умолчанию 12h).

## Тесты

```bash
cd backend
./gradlew :apps:publisher:integrationTest
./gradlew :apps:publisher:integrationTest -PincludeNightly=true   # + TC-PUB-01 10k
```

Матрица: `docs/qa/traceability-tc-pub.md`.

## Проверка хранилища медиа при запуске

Publisher не запускается, если S3 выключен или настроен неполно, когда активен профиль `prod` или `production`, либо его сеть использует настоящий API ВКонтакте, Telegram, Одноклассников или Max. Это работает и при пустом SPRING_PROFILES_ACTIVE. Для других окружений проверку можно принудительно включить через POSTS_MEDIA_REQUIRE_STORAGE=true. Значение false не отключает проверку для рабочего окружения.

Обязательны POSTS_S3_ENABLED=true, HTTP(S)-адрес POSTS_S3_ENDPOINT, непустые POSTS_S3_REGION, POSTS_S3_BUCKET, POSTS_S3_ACCESS_KEY и POSTS_S3_SECRET_KEY. При ошибке записывается media_storage_unconfigured с именами переменных. Локальный запуск, тесты и стенд с эмулятором могут работать без S3. Если файл отсутствует, публикация медиа завершается ошибкой, заглушка вместо файла не отправляется.
