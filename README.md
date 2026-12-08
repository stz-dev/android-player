# Lucen

Музыкальный плеер для Android: все песни телефона, Material 3 с матовым стеклом,
прямой вывод на USB ЦАП.

## Звук

| Куда | Как |
|---|---|
| USB ЦАП | свой драйвер (модуль `usbaudio`, libusb): в обход Android, с родной частотой файла и всеми битами; громкость регулятором ЦАПа, если он работает (bit-perfect), иначе цифровая с дизером |
| Телефон и Bluetooth | через Android: FLAC декодирует FFmpeg в float с родной частотой (24 бита не урезаются), MP3 — декодер телефона |

Кодек Bluetooth выбирает Android; плеер только показывает его.

## Сборка

APK собирает GitHub Actions при каждом пуше в `main` и кладёт его в Releases.
Подпись берётся из секрета `DEBUG_KEYSTORE_BASE64`.

## Лицензии

Драйвер в `usbaudio` следует протоколу из [tsrossa](https://github.com/yukaatsu/tsrossa)
(Apache-2.0) и собирается с [libusb](https://github.com/libusb/libusb) (LGPL-2.1).
Подробности в `usbaudio/README.md`.
