# Runbook: диагностика refresh VK ID (тестовый аккаунт)

Инструмент проверяет фактически выданные права, выполняет **одну** выбранную стратегию refresh и печатает обезличенный отчёт. Посты не публикуются, медиа не загружается. Боевые токены использовать нельзя.

Проверено на имитации и модульных тестах. Поведение живого VK ID этим прогоном не подтверждается.

## Переменные

| Переменная | Назначение |
|---|---|
| `POSTS_VK_REFRESH_STRATEGY` | `LEGACY` (по умолчанию, шлёт `scope`), `NO_SCOPE` (только диагностика), `SDK_COMPATIBLE` (query как у SDK и явный `scope`) |
| `POSTS_CHANNELS_VK_SCOPES` | Права публикации, например `groups wall photos video docs` |
| `POSTS_CHANNELS_VK_REDIRECT_URI` | Запасной `redirect_uri`, если в БД у старой записи пусто |
| `POSTS_VK_DIAG_TEST_ACCOUNT` | Обязательно `true` |
| `POSTS_VK_DIAG_ALLOW_LIVE` | `true` только для тестового аккаунта на `id.vk.ru` |
| `POSTS_VK_DIAG_STRATEGY` | Стратегия диагностики; иначе берётся `POSTS_VK_REFRESH_STRATEGY` |
| `POSTS_VK_DIAG_TOKEN_URI` | По умолчанию эмулятор `http://127.0.0.1:8090/oauth2/auth` |
| `POSTS_VK_DIAG_CLIENT_ID` | ID тестового приложения |
| `POSTS_VK_DIAG_REDIRECT_URI` | Тот же `redirect_uri`, что был на авторизации |
| `POSTS_VK_DIAG_DEVICE_ID` | `device_id` тестовой сессии |
| `POSTS_VK_DIAG_ACCESS_TOKEN` | Access token тестового аккаунта |
| `POSTS_VK_DIAG_REFRESH_TOKEN` | Refresh token тестового аккаунта |

Секреты задаются только в окружении процесса. В отчёт они не попадают.

## Запуск

Только проверка текущих прав:

```bash
POSTS_VK_DIAG_TEST_ACCOUNT=true ./tools/vk-id-refresh-diagnose.sh --inspect
```

Refresh одной стратегией и сравнение прав до/после:

```bash
POSTS_VK_DIAG_TEST_ACCOUNT=true \
POSTS_VK_DIAG_STRATEGY=SDK_COMPATIBLE \
./tools/vk-id-refresh-diagnose.sh
```

Код выхода `2` значит, что список прав сократился. Refresh token одноразовый: повторно гонять другую стратегию на том же токене нельзя.

На живом VK ID дополнительно нужен `POSTS_VK_DIAG_ALLOW_LIVE=true`. Сначала прогоните эмулятор.

## Если SDK_COMPATIBLE тоже сократил права

Используйте шаблон [vk-id-support-request-template.md](./vk-id-support-request-template.md). В обращение не кладите токены, `device_id`, `state`, client secret и персональные данные.

## Откат стратегии на проде

Вернуть `POSTS_VK_REFRESH_STRATEGY=LEGACY` и перезапустить api, publisher и ingest. Менять код и откатывать миграцию `V43` для этого не нужно. Колонка `oauth_redirect_uri` на `LEGACY` не влияет.

Полный порядок выкладки, переключения на `SDK_COMPATIBLE` и мониторинга метрик: [vk-id-refresh-rollout.md](./vk-id-refresh-rollout.md).
