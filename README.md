# Lucen

**Русский** · [English](#english)

Музыкальный плеер для Android: вся музыка с телефона, Material 3 с матовым стеклом и
прямой вывод на USB ЦАП своим драйвером.

## Возможности

- Все песни телефона: альбомы, исполнители, папки, избранное, плейлисты, поиск, выбор нескольких песен.
- Очередь с перемешиванием и повтором; очередь и место в песне сохраняются после перезапуска.
- Тексты песен: из файла или с lrclib.net, с подсветкой строки.
- Статистика прослушиваний.
- Таймер сна: пауза через 15–90 минут или в конце песни.
- Оформление: цвет, AMOLED-тёмная тема, размытие фона, скругления, плотность списков.

## Звук

| Куда | Как |
|---|---|
| USB ЦАП | Свой драйвер (libusb) в обход Android: родная частота файла и все биты (FLAC до 24 бит). На 100% громкости звук идёт без изменений (bit-perfect), ниже громкость меняется цифрово, с дизером. Настройки самого ЦАПа не трогаются |
| Телефон и Bluetooth | Через Android: FLAC декодирует FFmpeg в float с родной частотой, 24 бита не урезаются |

- ЦАП занят только пока играет музыка. На паузе, при звонке и когда звук берёт другое
  приложение, ЦАП сразу возвращается Android.
- Громкость при прямом выводе ограничена потолком (40% по умолчанию). **Перед первым
  включением прямого вывода вынь наушники из ушей.**
- Кодек Bluetooth выбирает Android, плеер только показывает его.

## Требования

- Android 12 или новее.
- 64-битный телефон (arm64-v8a): почти все телефоны с 2019 года.
- Для прямого вывода: USB ЦАП класса USB Audio 1.0 или 2.0.

## Конфиденциальность

Плеер ничего не собирает и не отправляет. Единственный сетевой запрос: поиск текста песни
на lrclib.net (название, исполнитель, альбом, длина). Его можно выключить в настройках.

## Установка

Скачай `lucen.apk` из [Releases](https://github.com/stz-dev/android-player/releases/latest)
и открой на телефоне. Обновления ставятся поверх.

## Сборка

APK собирает GitHub Actions при каждом пуше в `main` и кладёт его в Releases.

## Лицензии

Драйвер в `usbaudio` следует протоколу из [tsrossa](https://github.com/yukaatsu/tsrossa)
(Apache-2.0) и собирается с [libusb](https://github.com/libusb/libusb) (LGPL-2.1).
Подробности в `usbaudio/README.md`.

---

## English

A music player for Android: all the music on the phone, Material 3 with frosted glass, and
direct output to a USB DAC through its own driver. The interface is in Russian.

### Features

- All songs on the phone: albums, artists, folders, favourites, playlists, search, multi-select.
- Queue with shuffle and repeat; the queue and the position are kept across restarts.
- Lyrics from the file or from lrclib.net, with the current line highlighted.
- Listening statistics.
- Sleep timer: pause after 15–90 minutes or at the end of the song.
- Look: accent colour, AMOLED dark theme, background blur, corner radius, list density.

### Sound

| Where | How |
|---|---|
| USB DAC | Own driver (libusb) bypassing Android: the file's own sample rate and all its bits (FLAC up to 24-bit). At 100% volume the samples go out untouched (bit-perfect); below that the volume is digital, with dither. The DAC's own settings are never changed |
| Phone and Bluetooth | Through Android: FFmpeg decodes FLAC to float at the file's rate, 24 bits are kept |

- The DAC is held only while music plays. On pause, during a call, or when another app takes
  the audio, it goes back to Android at once.
- Direct output volume is capped (40% by default). **Take the earphones out of your ears
  before turning direct output on for the first time.**
- Android chooses the Bluetooth codec; the player only shows it.

### Requirements

- Android 12 or newer.
- A 64-bit phone (arm64-v8a): nearly every phone since 2019.
- For direct output: a USB Audio Class 1.0 or 2.0 DAC.

### Privacy

The player collects and sends nothing. The only network request is the lyrics lookup on
lrclib.net (title, artist, album, length), which can be turned off in the settings.

### Install

Download `lucen.apk` from [Releases](https://github.com/stz-dev/android-player/releases/latest)
and open it on the phone. Updates install over the old version.

### Licences

The driver in `usbaudio` follows the protocol of [tsrossa](https://github.com/yukaatsu/tsrossa)
(Apache-2.0) and is built with [libusb](https://github.com/libusb/libusb) (LGPL-2.1).
See `usbaudio/README.md`.
