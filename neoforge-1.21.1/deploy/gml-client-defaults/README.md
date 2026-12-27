# Графика SVO-Trigger

[Профиль клиента](../../distribution/client-config/config) содержит два JSON-файла для первой установки. Они поставляются по отдельности. Полный каталог `config` остаётся локальным исключением в GML.

| Файл | Поле | Начальное значение |
| --- | --- | --- |
| `config/cwb.json` | `windows.borderlessFullscreenType` | `windows:windowed` |
| `config/dynamic_fps.json` | `states.unfocused.frame_rate_target` | `30` |
| `options.txt` | `renderDistance` | `24` |

Cubes Without Borders выбирает этот способ вывода только на Windows при переходе в полноэкранный режим без рамки. Выбор оконного или полноэкранного режима остаётся за игроком. Настройки не задают разрешение, монитор, VSync или лимит кадров активного окна. Dynamic FPS по-прежнему использует штатный лимит свёрнутого окна.

## Действия игрока

Меняйте параметры в меню установленных модов. Для ручной настройки закройте игру, измените нужный файл в `game data/SVO-Trigger/config` и снова запустите клиент. Dynamic FPS сохраняет штатный лимит 1 FPS как отсутствие поля или пустой объект `{}`. Лаунчер сохраняет и такой файл.

Если нужно повторно получить настройки сборки только для одного из модов, переместите его файл в резервную папку вне игрового профиля и запустите обычную проверку через лаунчер. При этом вернутся настройки сборки для всего файла.

## Подготовка выпуска

1. Скопируйте два JSON-файла в `game data/SVO-Trigger/config`, а [стартовый `options.txt`](../../distribution/client-config/options.txt) в корень `game data/SVO-Trigger`. Стартовый файл задаёт дальность прорисовки и выбирает Fusion Connected Glass, если ZIP уже лежит в `resourcepacks` при первом запуске. Лаунчер скачивает файл в чистый профиль и сохраняет существующий `options.txt` игрока.
2. Убедитесь, что в локальных исключениях GML остались каталоги `game data/SVO-Trigger/config` и `game data/SVO-Trigger/resourcepacks`, а также файл `game data/SVO-Trigger/options.txt`. Сохраните исключение `game data/SVO-Trigger/svo-assets/fusion-connected-glass-1.0.1.zip`, чтобы SvoEntry мог подключать ZIP, уже установленный в старых профилях. При ручной установке игроки используют обычную папку `resourcepacks`.
3. Выполните штатную упаковку профиля и проверьте ответы для Windows и Linux. В каждом должны присутствовать два JSON и `options.txt`. Сравните публичные файлы по размеру и SHA-256 с исходниками.
4. Запустите проверку с настоящими библиотеками выпуска лаунчера. Для сборки проверки требуется .NET SDK 10. Укажите в `LauncherBin` каталог с `Gml.Client.dll` и соответствующими зависимостями.

```powershell
dotnet build .\VerifyDefaults.csproj -c Release "-p:LauncherBin=$LauncherBin"
dotnet .\bin\Release\net10.0\VerifyDefaults.dll ..\..\..\..\pack\ports\velocity4\client-config\config
```

Проверка создаёт отдельные временные каталоги. Она сравнивает список планируемых загрузок и удалений для чистого профиля, повторного запуска, обновления, возврата штатного значения и отсутствия ровно одного конфига.

Для проверки чтения и сохранения самими модами служит `PreferencesCheck.java`. В отдельном пустом каталоге создайте маркер `.test-only` и подкаталог `config` с двумя файлами пресета. Переменная `$clientCp` должна содержать JAR Cubes Without Borders, Dynamic FPS и библиотеки клиента NeoForge 1.21.1. Запускайте команды в этом отдельном каталоге. Укажите абсолютный путь к исходнику в `$probe`.

```powershell
javac -proc:none -cp "$clientCp" -d . "$probe"
java -Djava.awt.headless=true -cp ".;$clientCp" PreferencesCheck windows:windowed 30 minecraft:windowed 1
java -Djava.awt.headless=true -cp ".;$clientCp" PreferencesCheck minecraft:windowed 1 windows:windowed 72
java -Djava.awt.headless=true -cp ".;$clientCp" PreferencesCheck windows:windowed 72
```

Эта проверка использует реальные классы конфигурации и три отдельных запуска Java. Она не проверяет захват экрана конкретным драйвером или приложением Windows.
