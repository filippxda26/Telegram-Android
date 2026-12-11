# Подпись и выпуск Android

Релизный пакет Sloy использует идентификатор `io.github.filippxda26.sloy.web`. Отладочная сборка использует `io.github.filippxda26.sloy.web.dev`. Первый релиз закрепляет идентификатор пакета и сертификат APK. Сохраните оба для следующих версий, чтобы Android устанавливал обновления поверх приложения и сохранял его данные.

## Постоянный Keystore

Запустите `keytool` из JDK в закрытой папке вне любого Git-репозитория. Придумайте длинный уникальный пароль. При запросе пароля ключа используйте тот же пароль, что и у хранилища PKCS#12.

```powershell
keytool -genkeypair -v -keystore sloy-release.p12 -storetype PKCS12 -alias sloy-release -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity 10000
keytool -list -v -keystore sloy-release.p12 -alias sloy-release
```

Сохраните зашифрованную резервную копию `sloy-release.p12` и пароль отдельно. Из вывода `keytool -list` возьмите отпечаток **SHA256** сертификата. Удалите двоеточия и запишите полученные 64 символа в переменную GitHub Actions `ANDROID_CERTIFICATE_SHA256` репозитория Android.

Для загрузки самого хранилища в GitHub Secret передайте Base64 по стандартному вводу. Base64 служит форматом передачи файла.

```powershell
$keystorePath = (Resolve-Path -LiteralPath 'sloy-release.p12').Path
[Convert]::ToBase64String([IO.File]::ReadAllBytes($keystorePath)) | gh secret set ANDROID_KEYSTORE_BASE64 --repo filippxda26/Telegram-Android
gh secret set ANDROID_KEYSTORE_PASSWORD --repo filippxda26/Telegram-Android
gh secret set ANDROID_KEY_ALIAS --repo filippxda26/Telegram-Android
gh secret set ANDROID_KEY_PASSWORD --repo filippxda26/Telegram-Android
```

Вводите значения по запросу `gh`. Алиас из примера — `sloy-release`. Эти секреты также можно создать в **Settings → Secrets and variables → Actions → Secrets**.

Запишите в GitHub Secrets собственные `TELEGRAM_API_ID` и `TELEGRAM_API_HASH` из [API development tools](https://my.telegram.org/). Для релизного Android-пакета создайте приложение Firebase с идентификатором `io.github.filippxda26.sloy.web`. Передайте его конфигурацию тем же способом.

```powershell
$firebasePath = (Resolve-Path -LiteralPath 'google-services.json').Path
[Convert]::ToBase64String([IO.File]::ReadAllBytes($firebasePath)) | gh secret set ANDROID_GOOGLE_SERVICES_JSON_BASE64 --repo filippxda26/Telegram-Android
```

## Отдельный ключ подписи манифеста

Создайте зашифрованный закрытый ключ RSA для манифеста и сохраните его резервную копию. Этот ключ используется только для `update.json`.

```powershell
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -aes-256-cbc -out sloy-manifest-private.pem
openssl pkey -in sloy-manifest-private.pem -pubout -outform DER -out sloy-manifest-public.der
openssl pkey -in sloy-manifest-private.pem | gh secret set UPDATE_MANIFEST_PRIVATE_KEY --repo filippxda26/Telegram-Android
$publicKeyPath = (Resolve-Path -LiteralPath 'sloy-manifest-public.der').Path
[Convert]::ToBase64String([IO.File]::ReadAllBytes($publicKeyPath)) | gh variable set UPDATE_MANIFEST_PUBLIC_KEY --repo filippxda26/Telegram-Android
```

OpenSSL запрашивает пароль при чтении зашифрованного файла. Закрытая часть передаётся по каналу прямо в GitHub Secret. Клиент получает только открытый ключ. Храните закрытые файлы и пароли в своём защищённом хранилище вне репозитория.

## GitHub Actions

- **Mod checks** проверяет фильтр и создание подписанного манифеста.
- **Android validation build** собирает тестовый APK для ARM64 и проверяет чтение подписанного манифеста. Тестовая сборка использует отдельный идентификатор. В подписанную сборку входят все четыре архитектуры исходного клиента.
- **Integrate stable upstream** каждый час сверяет версию из опубликованного APK Telegram с официальным исходным кодом, интегрирует её в `integration` и запускает валидацию. При первом запуске `integration` создаётся из ветки по умолчанию; отдельная ветка `upstream` больше не нужна. Последний интегрированный официальный коммит определяется по общей истории Git. Новые изменения ветки по умолчанию также включаются в интеграцию. Конфликты останавливают процесс и создают задачу без дублирования. Ветка по умолчанию автоматически не изменяется. Ручной запуск повторяет валидацию даже без новой версии. Для часового расписания необходимо включить Actions и расписание в настройках форка.
- **Signed Android release** запускается вручную из `main` после её подготовки. Сценарий проверяет собственный сертификат APK, совпадение ключей манифеста и рост `versionCode`. APK, `update.json`, `update.json.sig` и `SHA256SUMS.txt` загружаются в черновик, затем сценарий публикует комплект.

Подпись манифеста выполняется алгоритмом RSA PKCS#1 v1.5 с SHA-256 по точным байтам `update.json`. Клиент проверяет подпись до чтения URL, а перед установкой проверяет размер, SHA-256, идентификатор приложения, номер версии, ABI и совпадение сертификата с установленной сборкой.

## Распознавание текста на устройстве

Распознавание отключено по умолчанию. При включении фильтр проверяет доступные в локальном кеше фотографии выбранных чатов. Tesseract получает фотографию на устройстве, а результат передаётся фильтру в памяти. Языковые данные для английского и русского встроены в APK. Исходный выпуск и лицензия моделей доступны в [tessdata_fast 4.1.0](https://github.com/tesseract-ocr/tessdata_fast/tree/65727574dfcd264acbb0c3e07860e4e9e9b22185).

## Тестовый API Telegram

Для проверки без собственных API-параметров соберите только отладочный APK:

```bash
./gradlew :TMessagesProj_AppStandalone:assembleAfatDebug -PmodTestApi=true -PmodValidationAbi=arm64-v8a
```

Флаг `modTestApi` включает демонстрационные параметры из исходного кода Telegram только в build type `debug`. На экране входа включите переключатель тестового сервера (Test DC). Формат номера дополнительно не ограничивается: можно использовать существующий аккаунт тестовой сети. Авторизация с демонстрационными параметрами требует включённого Test DC; наличие аккаунта и код подтверждения проверяет сервер Telegram. См. [документацию тестовых аккаунтов](https://core.telegram.org/api/auth#test-accounts). Тестовая сеть отдельна от основной; не вводите личные данные и не используйте реальные переписки. Синхронизация контактов при входе отключена. Для обычной отладочной сборки без этого флага по-прежнему действуют переменные окружения. Релизная сборка отвергает флаг и демонстрационные параметры. Демонстрационные APK предназначены только для разработки, не для распространения среди конечных пользователей.

## Фильтрация уведомлений

Включённый фильтр выбранного чата применяется также к обычным текстовым уведомлениям и подписям к медиа, если текст доступен клиенту. Используются те же правила, исключения, дата включения, настройка истории и восстановление отдельных сообщений. Уведомления о звонках, реакциях, историях, служебных событиях, защищённых медиа и сообщения без достоверного текста не подавляются. Для push проверяется только фактический текст из MESSAGE_TEXT, CHANNEL_MESSAGE_TEXT и CHAT_MESSAGE_TEXT, а не имя отправителя или подпись типа вложения. При загрузке непрочитанных сообщений и редактировании применяется та же проверка. Непрочитанные сообщения и их счётчики не удаляются. OCR фотографий в очереди уведомлений не выполняется: если доступна только картинка без текста, уведомление остаётся. Уже прозвучавший сигнал нельзя отменить задним числом.


## Локальный Windows runner Quietra

Из полной копии репозитория запустите в терминале администратора:

```bat
Quietra.bat
```

Установщик использует только C:\ProgramData\Quietra: android-sdk (platform 36,
build-tools 36.0.0, NDK 27.2.12479018 и 28.2.13676358, CMake 3.22.1), jdk-21,
gradle-cache и runner. Повторный запуск проверяет уже установленные компоненты
и не заменяет зарегистрированный runner. Для установки пакетов используется
Command-line Tools 22.0 с отдельным JDK, без новой оболочки Android CLI.
Существующие cmdline-tools/latest и загруженные компоненты сохраняются.
Для установки только SDK/JDK
используйте Quietra.bat -SdkOnly. Git for Windows должен быть установлен.
Если gh не авторизован, установщик запросит токен регистрации именно
filippxda26/Telegram-Android через Settings > Actions > Runners > New self-hosted runner.
Не публикуйте токен. Установщик не меняет переменные окружения всей системы
и не затрагивает Zanetra.

После появления runner с меткой quietra-build-pc в статусе Online/Idle запустите
Android validation build вручную, при необходимости с test_api. Имя runner может
отличаться от метки (например, имя компьютера). Для уже зарегистрированного
runner в C:\ProgramData\Quietra\runner без службы используйте run.cmd, не
регистрируйте его повторно. Рабочий каталог определяется GITHUB_WORKSPACE;
workflow генерирует local.properties в корне checkout и в Media3 со значением
sdk.dir=C:/ProgramData/Quietra/android-sdk, независимо от старых настроек.
Workflow использует Windows
PowerShell, локальный GRADLE_USER_HOME, Gradle build cache и сохраняет
промежуточные файлы CMake в рабочем каталоге. Gradle remote GitHub Actions
cache отключён. modValidationAbi ограничивает также компиляцию CMake в
TMessagesProj; обычные релизы без этого параметра сохраняют все ABI.

Репозиторий публичный: используйте этот постоянный runner только для
доверенного кода master/integration, не запускайте PR из форков. Автоматическая
интеграция upstream также запускает код на этом ПК; отключите расписание,
если предпочитаете проверять изменения вручную перед запуском. Для строгой
изоляции используйте отдельную машину или виртуальную машину. Окружение
выделено по каталогам, но Windows service использует Network Service, а
не изолированный контейнер. Остальные workflows не изменены.

## Скрытые сообщения в чате

При включённой фильтрации выбранного чата совпавшие сообщения не занимают места в обычной переписке. В меню чата пункт «Показать скрытые сообщения» временно показывает исходные сообщения; «Скрыть отфильтрованные сообщения» возвращает фильтрацию. При возврате в чат временный показ сбрасывается. Оригиналы не удаляются, правила, ранее восстановленные сообщения и фильтрация уведомлений не изменяются.
