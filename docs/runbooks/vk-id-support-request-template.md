# Шаблон обращения в поддержку VK ID

Использовать только если на **тестовом** аккаунте стратегия `SDK_COMPATIBLE` вернула сокращённый список прав. В текст нельзя включать access token, refresh token, `device_id`, `state`, client secret, телефон, email пользователя и другие персональные данные.

```text
Тема: VK ID refresh_token сокращает scope на тестовом приложении

Здравствуйте.

Приложение: <название, без секретов>
client_id: <числовой id приложения>
Стенд: тестовый аккаунт VK ID, не промышленные токены пользователей

Исходная авторизация:
- redirect_uri: <точный URI из настроек приложения>
- запрошенный scope: groups wall photos video docs
- ответ authorization_code содержал scope: <список без токенов>

Обновление токена выполнено форматом официального VK ID Web SDK refreshToken:
POST https://id.vk.ru/oauth2/auth?grant_type=refresh_token&client_id=<id>&device_id=<скрыто>&redirect_uri=<uri>&state=<скрыто>
Content-Type: application/x-www-form-urlencoded
Тело: refresh_token=<скрыто>
Параметр scope повторно не передавался.

Результат refresh:
- HTTP статус: <код>
- поле scope в ответе: <список или absent>
- account.getAppPermissions до refresh: <имена прав>
- account.getAppPermissions после refresh: <имена прав>
- пропавшие права: <список>

Ожидание: refresh token сохраняет ранее выданный набор прав, если пользователь их не отзывал.

Просьба проверить, почему refresh возвращает сокращённый scope, и какой формат запроса является поддерживаемым для серверного обновления токена VK ID.

Приложения:
- обезличенный отчёт tools/vk-id-refresh-diagnose.sh
- время проверки (UTC)
- стратегия POSTS_VK_REFRESH_STRATEGY=SDK_COMPATIBLE
```
