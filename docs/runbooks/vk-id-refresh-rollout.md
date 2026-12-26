# Runbook: обновление токена VK ID, диагностика и мониторинг

Инструкция для администраторов. Описывает выкладку защиты прав, переключение стратегии refresh, откат и метрики. Секреты, токены и персональные данные в тикеты и чаты не копировать.

Связанные материалы:

- [vk-id-refresh-diagnostics.md](./vk-id-refresh-diagnostics.md): проверка одной стратегии на тестовом аккаунте
- [vk-id-support-request-template.md](./vk-id-support-request-template.md): шаблон обращения в поддержку VK ID

## Что уже должно быть на стенде

1. Миграции `V42` (журнал прав и состояние подключения) и `V43` (`oauth_redirect_uri`) применены.
2. На `api`, `publisher` и `ingest` заданы одни и те же значения:
   - `POSTS_VK_REFRESH_STRATEGY` (`LEGACY` по умолчанию; `SDK_COMPATIBLE` тоже передаёт `scope`; `NO_SCOPE` только для диагностики)
   - `POSTS_CHANNELS_VK_SCOPES`
   - `POSTS_CHANNELS_VK_REDIRECT_URI`
3. Actuator отдаёт Prometheus: `GET /actuator/prometheus` на каждом из трёх сервисов.

Пользователь видит сводку на странице «Группы» в блоке «Подключение ВКонтакте»: статус, время обновления токена, срок действия, число групп, публикации на паузе и таблицу прав.

## Развёртывание

1. Выкатить релиз с миграциями и новым UI. Дождаться `readiness` у `api`, `publisher` и `ingest`.
2. Проверить, что `POSTS_VK_REFRESH_STRATEGY` пока равен `LEGACY`, если стенд ещё не переключали.
3. Открыть `/actuator/prometheus` и убедиться, что после первого refresh появились ряды:
   - `vk_token_refresh_total`
   - `vk_token_refresh_failures_total`
   - `vk_token_scope_loss_total`
   - `vk_accounts_missing_scopes`
   - `vk_publications_waiting_permissions`
   - `vk_refresh_duration_seconds`
4. На странице «Группы» нажать «Проверить доступ» у тестового пространства и сверить статус подключения.

Стратегию на этом шаге менять не обязательно. Сначала зафиксируйте базовые значения метрик.

## Переключение `LEGACY` → `SDK_COMPATIBLE`

Refresh token VK ID одноразовый. Стратегию меняют сразу на всех процессах, которые обновляют токен: `api`, `publisher`, `ingest`.

1. На тестовом аккаунте выполните диагностику:

```bash
POSTS_VK_DIAG_TEST_ACCOUNT=true \
POSTS_VK_DIAG_STRATEGY=SDK_COMPATIBLE \
./tools/vk-id-refresh-diagnose.sh
```

Код выхода `2` значит, что список прав сократился. Тогда стратегию на прод не переключайте и используйте шаблон обращения в поддержку.

2. Если диагностика прошла, задайте во всех трёх сервисах:

```bash
POSTS_VK_REFRESH_STRATEGY=SDK_COMPATIBLE
```

3. Перезапустите `api`, `publisher` и `ingest`. Смешивать `LEGACY` на одном сервисе и `SDK_COMPATIBLE` на другом нельзя: следующий refresh возьмёт стратегию того процесса, который первым обновил токен.

4. В течение ближайших циклов refresh смотрите:

```promql
sum by (strategy, outcome) (increase(vk_token_refresh_total[15m]))
sum by (strategy, reason) (increase(vk_token_refresh_failures_total[15m]))
sum by (scope) (increase(vk_token_scope_loss_total[15m]))
vk_accounts_missing_scopes
vk_publications_waiting_permissions
histogram_quantile(0.95, sum by (le, strategy) (rate(vk_refresh_duration_seconds_bucket[15m])))
```

Ожидаемая картина: растёт `vk_token_refresh_total{strategy="SDK_COMPATIBLE",outcome="success"}`, `vk_token_scope_loss_total` не увеличивается, `vk_accounts_missing_scopes` не растёт.

Метки `social_account_id`, `user_id` и `workspace_id` в этих рядах отсутствуют специально: идентификаторы нельзя добавлять в labels.

## Откат

1. Вернуть `POSTS_VK_REFRESH_STRATEGY=LEGACY` на `api`, `publisher` и `ingest`.
2. Перезапустить эти сервисы.
3. Код откатывать не нужно. Миграцию `V43` тоже не откатывайте: колонка `oauth_redirect_uri` на `LEGACY` не влияет.
4. Проверьте, что новые refresh идут с `strategy="LEGACY"`, а `vk_token_refresh_failures_total` не растёт быстрее базовой линии.

Если после отката аккаунт остался в состоянии «требуется восстановление разрешений» или «требуется переподключение», пользователь восстанавливает доступ кнопкой «Переподключить ВКонтакте» на странице «Группы». После возврата права `wall` публикации из `waiting_permissions` возобновляют кнопкой «Возобновить публикации». Просроченные задачи требуют подтверждения и не создаются повторно.

## Мониторинг

| Метрика | Тип | Зачем смотреть |
|---|---|---|
| `vk_token_refresh_total` | counter, labels `strategy`, `outcome` | Успехи, отказы, неподтверждённые права, потеря scope |
| `vk_token_refresh_failures_total` | counter, labels `strategy`, `reason` | Таймауты, `invalid_grant`, пустой ответ |
| `vk_token_scope_loss_total` | counter, label `scope` | Потеря `wall`, `photos` и других прав после refresh |
| `vk_accounts_missing_scopes` | gauge | Сколько аккаунтов сейчас без нужных прав |
| `vk_publications_waiting_permissions` | gauge | Сколько публикаций стоит на паузе |
| `vk_refresh_duration_seconds` | timer, label `strategy` | Длительность refresh |

Имеет смысл алертить, если за 15 минут:

- `increase(vk_token_scope_loss_total[15m]) > 0`
- `increase(vk_token_refresh_failures_total[15m])` заметно выше обычного
- `vk_accounts_missing_scopes` или `vk_publications_waiting_permissions` растут без разбора инцидента

В логах ищите `vk.account.publishing.resumed`. Токены в логах и метриках быть не должны.

## Действия в интерфейсе

- «Проверить доступ» обновляет диагностику живой проверкой.
- «Переподключить ВКонтакте» запускает мастер OAuth.
- «Подробнее об ошибке» показывает короткое объяснение без стектрейса и токенов.
- «Возобновить публикации» возвращает задачи из `waiting_permissions` в работу после восстановления прав.
