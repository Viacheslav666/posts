# Единая безопасная очередь грабберных публикаций VK (карта путей и спецификация)

**Статус:** актуально для `main` (`5342db77`, включает PR #183–#190).  
**Область действия:** только публикации на стены ВКонтакте (`publications.network = 'vk'`, `posts.content_kind <> 'story'`), созданные грабберами (`posts.source_type IN ('grabber', 'rss')`), включая `wall.post` и нативный `wall.repost`.

---

## 1. Итоговые правила продукта (решения владельца от 31.12.2026)

1. **Охват.** Очередь и лимит применяются **только** к постам грабберов (`source_type IN ('grabber', 'rss')`; RSS идёт через `GrabberPostFactory` и помечается `source_type = 'rss'`). Ручные посты (`manual`), «Опубликовать сейчас», календарь, API, импорт, кросспостинг (`crosspost`), автопубликация (`autopub`), другие соцсети (Telegram, OK, MAX), VK Stories, комментарии, редактирование, удаление и модерация предложки идут **вне очереди**: публикуются в любое время, не расходуют суточный лимит и не задерживаются очередью.
2. **Независимость аккаунтов VK.** Каждый подключённый `social_account_id` — полностью независимая сущность со своим бюджетом, интервалами, паузами и часовым поясом (`social_accounts.timezone`, по умолчанию `Europe/Samara`). Общего бюджета между аккаунтами или пространствами нет; пауза или ошибка одного аккаунта не влияет на другие.
3. **Интервал между публикациями граббера.** Случайный шаг **180–300 секунд** (3–5 минут), выбирается сервером один раз на слот и сохраняется в PostgreSQL (для тестов инжектируется детерминированный RNG; расписание не равномерное). Запрещено отправлять раньше 180 секунд после предыдущей фактической отправки граббера или незавершённой попытки с неизвестным исходом. После задержек залпа нет: следующий слот пересчитывается от фактической отправки.
4. **Суточный потолок.** Максимум `N` грабберных публикаций на аккаунт в любом **скользящем 24-часовом окне** `(t - 24h, t]` с учётом зарезервированных слотов при планировании. `N` — настройка аккаунта (`social_accounts.grabber_daily_limit`), по умолчанию **400** (на пилоте может быть снижена до 150–200). Единица учёта — одна публикация в одной группе (пост на 30 групп = 30 мест). При достижении потолка вычисляется точное следующее доступное время.
5. **Круглосуточный режим.** Дневного окна 07:00–21:00 нет: грабберные посты выходят днём и ночью. Часовой пояс задаётся у каждого аккаунта отдельно (используется для отображения/календаря; смена часового пояса не сбрасывает скользящий лимит и интервал).
6. **Срок актуальности грабберных постов.** Грабберный пост, не вышедший в течение **24 часов** (настраивается на уровне правила граббера, по умолчанию `PT24H`) с момента попадания в очередь, отменяется с отдельным кодом `grabber_expired`. Отменённые грабберные посты скрываются из списков через 24 часа после отмены (мягкое скрытие `safe_queue_expired_hidden_at`, без удаления из БД). Ручные посты автоматически не отменяются и не скрываются.
7. **Совместимость с действующими политиками:**
   - **#188 (`waiting_permissions`, 4 часа):** `VkOverdueWaitingPermissionsScheduler` и порог `PT4H` не меняются. Ожидание слота — отдельная причина/состояние (`waiting_slot` / `failed_retryable` без инкремента попыток), никогда не отменяется правилом 4 часов.
   - **#189 / #190 (refresh и повторы VK ID):** не меняются.
   - **Ошибки VK 9 / 14 / 29 (`SafeScheduleFuse`):** сохраняется пер-аккаунтная защита (29 >= 24 ч); выход из паузы по одному слоту без залпа. Переподключение никогда не сбрасывает интервал или лимит.
   - **Ротация граббера (#184):** семантика «один материал -> одна подходящая группа» сохраняется там, где её выбрал пользователь; граббер со всеми целями сохраняет полный список получателей. Выбор получателей отделён от распределения времени.
8. **Флаг включения.** Пер-аккаунтный флаг `social_accounts.grabber_safe_queue_enabled` (по умолчанию `false`). При выключенном флаге поведение полностью идентично текущему.

---

## 2. Карта всех путей от создания поста до внешнего запроса VK

### 2.1. Точки создания записей в `publications`

Во всём бэкенде `PublicationEntity` создаётся ровно в **четырёх** местах:

| # | Источник / класс | `posts.source_type` | Граббер? | Где задаётся время (`run_at` / слот) | Где проверяется право на отправку | Как повторно попадает в очередь |
|---|---|---|---|---|---|---|
| 1 | `GrabberPostFactory` (`libs:grabber`) | `grabber` или `rss` (`"rss".equals(rule.getType())`) | **Да** | `SafeAutoScheduleService.plan/reserve` (#184, шаг 216 +- 25 с, лимит 400/день UTC/tz, выбирает 1 группу) или расписание правила | `PublicationProcessor` (fuse, permissions gate, `VkAccountPublishLimiter`, в PR-1: `VkGrabberQueueJdbc`) | `PublicationDispatcherJdbc.claimDue` -> RabbitMQ -> `PublicationProcessor`; ошибки -> `failed_retryable` + `next_attempt_at` |
| 2 | `PostServiceImpl` (`apps:api`) | `manual` (см. сюрприз п. 2.4 при дублировании!) | **Нет** | `PostServiceImpl` (`scheduledAt` или `now` для «Опубликовать сейчас») | `PublicationProcessor` (permissions gate, `VkAccountPublishLimiter`) | `PublicationDispatcherJdbc.claimDue` или `PublicationServiceImpl.retry` |
| 3 | `CrosspostPostFactory` (`libs:crosspost`) | `crosspost` | **Нет** | `now` / задержка правила кросспостинга | `PublicationProcessor` | `PublicationDispatcherJdbc.claimDue` |
| 4 | `AutopubPublisher` (`libs:autopub`) | `autopub` | **Нет** | `AutopubDispatchScheduler` -> `now` | `PublicationProcessor` | `PublicationDispatcherJdbc.claimDue` |

### 2.2. Прямые внешние вызовы VK `wall.post`, `wall.repost`, `execute`

| Класс и метод | VK метод | Идёт через `publications`? | Относится к грабберу? | Примечания |
|---|---|---|---|---|
| `VkSocialAdapter.publish` (`libs:social-vk`, строки 173–181) | `wall.post` | Да (`PublicationProcessor.invokeSocial`) | Да (если `source_type IN ('grabber','rss')`) | Основной путь публикации на стену; media upload выполняется до вызова |
| `VkSocialAdapter.publishRepost` (`libs:social-vk`, строки 1280–1288) | `wall.repost` | Да (`PublicationProcessor.invokeSocial`) | Да (если `source_type = 'grabber'`) | Нативный репост без `guid`; сверка на ретрае через `copy_history` |
| `VkSocialModerationAdapter.publishSuggested` (`libs:social-vk`, строка 125) | `wall.post` | **Нет** | **Нет** | Модерация предложки (`automation-suggest`); вызывает `wall.post` напрямую мимо `PublicationProcessor` |
| `VkSocialModerationAdapter.executeBatch` (`libs:social-vk`, строки 347, 452) | `execute` (`API.wall.post(...)`) | **Нет** | **Нет** | Пакетная публикация предложки через VK `execute` |

### 2.3. Цепочка диспетчеризации, исполнения и повторов

1. **Диспетчер (`apps:scheduler`):** `DispatchScheduler` -> `PublicationDispatchService` -> `PublicationDispatcherJdbc.claimDue`. Выбирает `state IN ('pending', 'failed_retryable') AND run_at <= :horizon AND (next_attempt_at IS NULL OR next_attempt_at <= :horizon)` с `FOR UPDATE SKIP LOCKED`, переводит в `queued` и отправляет команду в RabbitMQ. **Важно:** `publications.run_at` — ключ партиционирования и часть FK из `publication_attempts`, менять его у существующих строк нельзя; перенос времени выполняется через `next_attempt_at` (и новое поле `safe_queue_slot_at`).
2. **Исполнитель (`apps:publisher`):** `PublicationProcessor.process`:
   - `PublicationLifecycleJdbc.claimQueued`: `queued` -> `in_progress`, `attempts = attempts + 1`.
   - Проверка `SafeScheduleFuse.activePause` для `source IN ('grabber', 'rss')`.
   - `PrePublishHook` (ОРД fail-closed и др.).
   - `ChannelAccessResolver.publishGate` -> при отсутствии прав `waiting_permissions` (политика #188).
   - Если `attempts > 1`: сверка `reconcile` (поиск уже опубликованной записи в VK до повторной отправки).
   - `VkAccountPublishLimiter.tryAcquire` (см. п. 2.4).
   - Загрузка медиа: `mediaPublishSupport.enrichDetailed`.
   - Запись `remotePostRegistryJdbc.insertIntent`.
   - **PR-1 Pre-Send Guard (`VkGrabberQueueJdbc.tryAcquireSendPermit`):** выполняется **после** загрузки медиа и **непосредственно перед** `invokeSocial`, в одной транзакции под блокировкой `social_accounts ... FOR UPDATE`.
   - Внешний вызов `invokeSocial` (см. повторные вызовы в п. 2.4).
   - Успех: `recordSendSuccess` -> `vkAccountPublishLimiter.recordWallPost` -> `finishSuccess`.
   - Неизвестный исход (`ErrorClass.UNKNOWN_OUTCOME`, `TimeoutException`): `recordSendUnknownOutcome` (слот удерживается до сверки `reconcile`).
   - Явный отказ: `recordSendRefused` (бюджет не расходуется); ошибки 9/14/29 -> `SafeScheduleFuse.trip`.
3. **Задачи `apps:scheduler`:**
   - `VkOverdueWaitingPermissionsScheduler`: каждые 5 минут отменяет `waiting_permissions` старше 4 часов (`VkAccountIncidentJdbc.cancelExpiredWaitingPermissions`). Не трогает `pending` / `failed_retryable` (ожидание слота изолировано).
   - `VkNarrowedRefreshRetryScheduler`, `VkTokenRefreshScheduler`: обновление токенов VK ID (#189/#190), не касаются очереди слотов.
   - `PublicationLifecycleJdbc.reaperStuck`: возвращает зависшие `in_progress` / `queued` с истёкшим `locked_until`.

### 2.4. Найденные риски и пути обхода (сюрпризы в коде)

1. **`VkAccountPublishLimiter` (`libs:ratelimit`) не гарантирует единый лимит между контейнерами:**
   - Проверки `dailyCount` (календарный день UTC, а не скользящие 24 ч) и `lastPublishAt` раздельные, без атомарной транзакции.
   - `recordWallPost` вызывается только **после** успешного ответа VK (`PublicationProcessor:299`), поэтому два параллельных воркера могут одновременно пройти `tryAcquire`.
   - При недоступности Redis класс деградирует в локальные `ConcurrentHashMap` (`localPace`, `localDaily`) внутри одного JVM-процесса, что полностью теряет синхронизацию между контейнерами.
   - По умолчанию `minIntervalBetweenGroups = Duration.ZERO` и `dailyWallPostLimit = 0` (выключен).
   - **Решение в PR-1:** PostgreSQL (`vk_grabber_slot_reservations` + `SELECT ... FOR UPDATE` на `social_accounts`) становится единственным источником истины для безопасной очереди граббера; отказ Redis не обходит гарантию.
2. **Три вызова `invokeSocial` внутри одного `PublicationProcessor.handleClaim` (строки 252, 275, 292):**
   - Строка 252: основной вызов.
   - Строка 275: мгновенный повтор при ошибке VK №5 после обнаружения свежего `token_version` в БД.
   - Строка 292: повтор при `VkAttachmentRejected` после сброса account-кэша медиа и повторной загрузки вложений.
   - **Решение в PR-1:** разрешение `in_flight` берется один раз перед блоком `try { invokeSocial }` и закрывается один раз по итоговому результату блока (нет двойного учёта и двойной отправки).
3. **`VkAccountIncidentJdbc.staggerOverduePublications` (3 вызывающих точки: `restoreChannelsAfterWall`, `releaseWaitingPermissions`, `ChannelServiceImpl:785`):**
   - Расставляет `next_attempt_at` с шагом 10–20 минут без учёта новой безопасной очереди граббера. В PR-1 жёсткая pre-send проверка в `PublicationProcessor` не даст отправить пост раньше 180 с или сверх суточного лимита; в PR-2 `staggerOverduePublications` будет переведён на общий планировщик слотов.
4. **Дублирование поста в `PostServiceImpl.java:973`:**
   - `copy.setSourceType(source.getSourceType() == null ? "manual" : source.getSourceType())` — если пользователь вручную продублирует грабберный пост, копия унаследует `source_type = 'grabber'`. Зафиксировано для PR-2 (решить: ручная копия должна становиться `manual`).
5. **12-часовой лимит `PublisherProperties.maxAgeAfterRunAt`:**
   - При длительном ожидании слота (например, >12 ч при достижении суточного лимита) обычный backoff может перевести публикацию в `failed_permanent` (`attempts_exhausted`).
   - **Решение в PR-1:** отложенное ожидание слота использует `deferWithoutAttempt` (не увеличивает `attempts`), а при сбоях во время активного окна актуальности граббера не применяется 12-часовой обрыв — действует срок актуальности правила (`expires_at`, по умолчанию 24 ч).
6. **Независимость модулей (#184):**
   - `SafeAutoSchedulePlanner` и `SafeAutoScheduleService` находятся в `libs:grabber`, от которого не зависят `apps:publisher` и `apps:scheduler`.
   - **Решение в PR-1:** общий модуль `ru.posts.persistence.vkqueue` размещён в `libs:persistence` (базовая библиотека без циклических зависимостей, доступная `libs:grabber`, `apps:publisher`, `apps:scheduler`, `apps:api`).

---

## 3. План реализации (PR-1 .. PR-4)

- **PR-1 (текущий PR — ядро, режим по умолчанию ВЫКЛ):**
  - Миграция `V67__vk_grabber_safe_queue.sql` (настройки аккаунта `grabber_safe_queue_enabled`, `grabber_daily_limit`, `timezone`; поля слота/версии/причины/скрытия в `publications`; таблица `vk_grabber_slot_reservations` с частичными уникальными индексами).
  - Общий планировщик `VkGrabberSlotPlanner` (случайный шаг 180–300 с, скользящее 24-часовое окно, пакетное планирование без per-group запросов, управляемые часы и RNG).
  - Сервис PostgreSQL `VkGrabberQueueJdbc` (блокировка на аккаунт, транзакционное резервирование, жёсткая pre-send проверка, один `in_flight` на аккаунт, удержание `unknown_outcome`, срок актуальности `grabber_expired` + мягкое скрытие через 24 ч).
  - Интеграция pre-send проверки в `PublicationProcessor`.
  - Модульные, PostgreSQL-интеграционные (Testcontainers, 2 конкурентных исполнителя) и эмуляторные тесты.
- **PR-2 (источники, повторы, паузы, восстановление и совместимость с #184):**
  - Перевод `GrabberPostFactory` / `SafeAutoScheduleService` на `VkGrabberQueueJdbc` (отделение выбора получателей от распределения времени, замена шага 216 +- 25 с на 180–300 с без двойной задержки, сохранение ротации «1 материал -> 1 группа» там, где она выбрана).
  - Согласование `VkAccountIncidentJdbc.staggerOverduePublications`, `SafeScheduleFuse` и периодической очистки просроченных грабберных слотов в `apps:scheduler`.
  - Применение фильтра мягкого скрытия отменённых грабберных постов старше 24 ч в запросах списков постов.
- **PR-3 (UI и API):**
  - Раздел «Посты -> Все посты» (`frontend/apps/web/src/features/posts/components/posts-list-page.tsx`), редактор, календарь, настройки аккаунта VK (включение режима, дневной лимит, часовой пояс), предпросмотр/подтверждение, счётчики, русские причины переноса, обновление OpenAPI и сгенерированного клиента.
- **PR-4 (подготовка пилота и эксплуатации):**
  - Read-only отчёт/предпросмотр существующей очереди, метрики, нагрузочный тест на стенде (3 000 групп / 10 000 задач), инструкция по пилоту и откату. Без фактического включения на проде.


## PR-2 Hardening & Operational Rules

- **Native VK deferred publish (`publish_date`)**: When safe-queue mode is enabled for a VK account, grabber wall deliveries use **local waiting only**. `GrabberPostFactory` does not write `vkPublishDate` into `post_variants.options`, and `PublicationProcessor` defensively strips `vkPublishDate` before `invokeSocial`, so VK never receives `publish_date` for safe-queue grabber deliveries.
- **Enable-mode (решение 02.01.2027)**: включение режима записывает `social_accounts.grabber_safe_queue_enabled_at` и не трогает уже стоящие доставки: без резервирования, без сдвига `next_attempt_at`, без отмены по свежести. Грабберные доставки, созданные до включения, публикуются как при выключенном режиме (включая лимитер аккаунта VK и нативный `publish_date`), но после успешной отправки учитываются в лимите. Self-heal резервирует только грабберные доставки с `created_at >= grabber_safe_queue_enabled_at`.
- **Двойной лимит по всем постам (решение 02.01.2027)**: `grabber_daily_limit` проверяется по скользящим 24 часам и по календарным суткам в часовом поясе аккаунта. Оба счётчика учитывают все успешные публикации аккаунта на стены VK независимо от источника, плюс активные `unknown_outcome`; истории VK и другие сети не учитываются. Ручные посты лимитом не задерживаются, но расходуют бюджет.
- **Independent freshness flag**: Mode-independent grabber freshness (per-rule TTL from queue entry, default `PT24H`) is gated behind `posts.vk.grabber-freshness.enabled` (default `false`). On startup, `VkGrabberSafeQueueScheduler` logs whether freshness is enabled and the read-only count (`wouldCancelCount`) of grabber deliveries that would be cancelled if enabled now.
- **Queue-side `unknown_outcome` reconciliation**: `VkGrabberUnknownOutcomeReconciler` (registered via `VkGrabberReconcileAutoConfiguration`) periodically reconciles `unknown_outcome` reservations older than `posts.vk.grabber-unknown-outcome-reconcile-delay` (default `PT2M`) using `SocialAdapter.reconcile`:
  - `CONFIRMED` -> marks reservation `consumed` with `remote_post_id` and marks publication succeeded.
  - `NOT_FOUND` -> releases `unknown_outcome` and replans the delivery to a new future slot (no immediate resend, no attempt burn).
  - `INCONCLUSIVE` -> keeps `unknown_outcome` and surfaces `vk_grabber_unknown_outcome_stuck` after 15m without resending.
