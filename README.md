# Glass Player

Музыкальный плеер для Android: все песни телефона, Material 3 с матовым стеклом,
вывод на USB ЦАП.

## Режимы вывода

| Режим | Что делает | Ограничения |
|---|---|---|
| Обычный | через микшер Android | возможен ресемплинг |
| Системный bit-perfect | `AudioMixerAttributes` (Android 14+) | только 16 бит; зависит от прошивки |
| USB-драйвер | [libusbdac](https://github.com/ostrichbat2k/libusbdac) v0.3.0 | экспериментально |

## Сборка

APK собирает GitHub Actions при каждом пуше в `main` и кладёт его в Releases.
Подпись берётся из секрета `DEBUG_KEYSTORE_BASE64`.

## Лицензия

libusbdac распространяется под GPL-3.0-or-later. Если раздавать плеер другим людям,
его исходники тоже нужно открыть под GPL.
