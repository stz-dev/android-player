// Lucen's USB audio driver: plays PCM on a USB Audio Class 1 or 2 DAC through libusb, past
// Android's mixer.
//
// The protocol handling (descriptor parsing, interface claiming, sample rate and clock
// requests, volume requests, the TPDF dither) follows tsrossa by yukaatsu,
// https://github.com/yukaatsu/tsrossa, Apache License 2.0. The streaming engine, the ring
// buffer, feedback handling, the volume check and the JNI bridge are Lucen's own.

#include <jni.h>
#include <android/log.h>
#include <libusb.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <sys/syscall.h>
#include <pthread.h>
#include <sched.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cmath>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace {

constexpr const char *kTag = "LucenUsb";

// The sample formats that Kotlin hands over.
constexpr int kFormat8 = 0;
constexpr int kFormat16 = 1;
constexpr int kFormat24 = 2;
constexpr int kFormat32 = 3;
constexpr int kFormatFloat = 4;

// 24 transfers of 8 ms: the DAC keeps playing through ~190 ms of a busy phone (app switches,
// the notification shade) before it would run dry.
constexpr int kTransfers = 24;
constexpr int kFeedbackTransfers = 3;
// Decoded sound waiting for the DAC. Long enough that a playback thread held up by Android
// (switching apps) does not leave the DAC without sound; seek and pause drop it at once.
// UsbAudioOutput.bufferFrames in the app must say the same.
constexpr double kRingSeconds = 1.5;

/** A control transfer's result: bytes on success, an error name otherwise. */
const char *outcome(int r) { return r >= 0 ? "готово" : libusb_error_name(r); }

int64_t nowNs() {
    timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + ts.tv_nsec;
}

std::mutex gLogLock;
std::deque<std::string> gLog;

void note(const char *format, ...) {
    char text[512];
    va_list args;
    va_start(args, format);
    vsnprintf(text, sizeof text, format, args);
    va_end(args);
    __android_log_write(ANDROID_LOG_INFO, kTag, text);
    char stamp[24];
    snprintf(stamp, sizeof stamp, "%06lld ", static_cast<long long>((nowNs() / 1000000) % 1000000));
    std::lock_guard<std::mutex> lock(gLogLock);
    gLog.emplace_back(std::string(stamp) + text);
    while (gLog.size() > 300) gLog.pop_front();
}

/** Decorrelated triangular dither, one SplitMix64 stream per channel (as in tsrossa). */
class Dither {
public:
    double next(int channel) {
        const int i = channel & 7;
        return uniform(i) - uniform(i);
    }

private:
    static constexpr uint64_t kWeyl[8] = {
        0x9E3779B97F4A7C15ULL, 0xD1B54A32D192ED03ULL, 0x94D049BB133111EBULL, 0xBF58476D1CE4E5B9ULL,
        0xDB4F0B9175AE2165ULL, 0xA0761D6478BD642FULL, 0xE7037ED1A0B428DBULL, 0x8EBC6AF09C88C6E3ULL,
    };
    uint64_t state[8] = {
        0x9E3779B97F4A7C15ULL, 0xBF58476D1CE4E5B9ULL, 0x243F6A8885A308D3ULL, 0x13198A2E03707344ULL,
        0xA4093822299F31D0ULL, 0x082EFA98EC4E6C89ULL, 0x452821E638D01377ULL, 0xBE5466CF34E90C6CULL,
    };

    double uniform(int i) {
        uint64_t z = (state[i] += kWeyl[i]);
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ULL;
        z = (z ^ (z >> 27)) * 0x94D049BB133111EBULL;
        z ^= z >> 31;
        return static_cast<double>(z >> 11) * (1.0 / 9007199254740992.0);
    }
};

/** One playback alternate setting of an AudioStreaming interface. */
struct Alt {
    int iface = -1;
    int alt = -1;
    uint8_t ep = 0;
    int maxPacket = 0;
    int interval = 1;
    int subframe = 0;
    int bits = 0;
    int channels = 0;
    int sync = 0;  // 0 none, 1 asynchronous, 2 adaptive, 3 synchronous
    uint8_t feedbackEp = 0;
    int feedbackMax = 0;
    bool rateControl = true;
    std::vector<uint32_t> rates;  // UAC1 discrete rates
    uint32_t minRate = 0;         // UAC1 continuous range
    uint32_t maxRate = 0;
};

struct Range {
    int16_t min = 0;
    int16_t max = 0;
    int16_t res = 256;
    bool valid = false;
};

struct Dac;

struct Slot {
    Dac *dac = nullptr;
    libusb_transfer *transfer = nullptr;
    uint8_t *buffer = nullptr;
    int realFrames = 0;
    uint32_t generation = 0;
};

const uint32_t kCommonRates[] = {44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000, 705600, 768000};

void LIBUSB_CALL onData(libusb_transfer *transfer);
void LIBUSB_CALL onFeedback(libusb_transfer *transfer);

struct Dac {
    libusb_context *ctx = nullptr;
    libusb_device_handle *handle = nullptr;
    int fd = -1;
    int uac = 1;
    int acIface = -1;
    int speed = LIBUSB_SPEED_UNKNOWN;

    int fuId = -1;
    bool fuMaster = false;
    bool fuChannels = false;
    int fuChannelCount = 0;
    Range masterRange;
    Range channelRange;

    int clockId = -1;
    int clockSelectorId = -1;
    std::vector<uint32_t> clockRates;

    std::vector<int> claimed;
    std::vector<Alt> alts;

    std::thread events;
    std::atomic<bool> eventsRun{false};

    // The running stream.
    Alt cur;
    bool haveCur = false;
    uint32_t rate = 0;
    int fps = 1000;
    int bytesPerFrame = 0;
    int maxFramesPerPacket = 0;
    int packets = 8;
    std::vector<Slot *> slots;
    std::vector<Slot *> feedbackSlots;
    std::atomic<int> activeData{0};
    std::atomic<int> activeFeedback{0};
    std::atomic<bool> streaming{false};
    // Feedback keeps running while a drop cancels the data transfers.
    std::atomic<bool> feedbackRun{false};
    std::atomic<bool> playing{false};
    std::atomic<bool> dead{false};
    std::atomic<uint32_t> generation{0};
    uint64_t accum = 0;
    uint64_t nominalQ16 = 0;
    std::atomic<uint64_t> feedbackQ16{0};
    std::vector<int> packetFrames;
    std::vector<int32_t> scratch;
    int64_t errorWindowNs = 0;
    int errorCount = 0;

    // Decoded samples waiting for the DAC: 32-bit, left-justified, interleaved.
    std::mutex ringLock;
    std::vector<int32_t> ring;
    size_t ringFrames = 0;
    size_t ringHead = 0;
    size_t ringCount = 0;

    std::atomic<int64_t> framesPlayed{0};
    std::atomic<int64_t> framesWritten{0};
    std::atomic<int64_t> lastCompleteNs{0};
    std::atomic<int> underruns{0};

    // Proof of the path, for the report: what went over USB and whether it was changed.
    std::atomic<uint64_t> packetsSent{0};
    std::atomic<uint64_t> packetErrors{0};
    std::atomic<uint64_t> transferErrors{0};
    std::atomic<uint64_t> samplesExact{0};
    std::atomic<uint64_t> samplesChanged{0};
    std::atomic<uint32_t> confirmedRate{0};

    // Moments when the DAC ran out of sound while playing, and the longest wait for USB.
    std::atomic<int64_t> hungrySinceNs{0};
    std::atomic<int> hungerCount{0};
    std::atomic<int> longestHungerMs{0};
    int64_t lastAnswerNs = 0;
    std::atomic<int> longestAnswerMs{0};

    // Volume, done on the samples; the DAC's own control is left alone.
    double lastDb = -INFINITY;
    bool volumeKnown = false;
    std::atomic<double> digitalGain{0.0};
    std::atomic<float> playerGain{1.0f};
    std::atomic<bool> untouched{false};
    double gain = 0.0;
    double smoothing = 0.005;
    Dither dither;

    // ---- control requests -------------------------------------------------------------

    int ctrlIn(uint8_t request, uint16_t value, uint16_t index, uint8_t *data, uint16_t length) const {
        return libusb_control_transfer(handle, 0xA1, request, value, index, data, length, 300);
    }

    int ctrlOut(uint8_t request, uint16_t value, uint16_t index, uint8_t *data, uint16_t length) const {
        return libusb_control_transfer(handle, 0x21, request, value, index, data, length, 300);
    }

    uint16_t fuIndex() const { return static_cast<uint16_t>((fuId << 8) | (acIface & 0xFF)); }

    bool readVolume(int channel, int16_t &out) const {
        uint8_t data[2] = {0, 0};
        const int r = ctrlIn(uac == 2 ? 0x01 : 0x81, static_cast<uint16_t>((0x02 << 8) | channel), fuIndex(), data, 2);
        if (r != 2) return false;
        out = static_cast<int16_t>(data[0] | (data[1] << 8));
        return true;
    }

    Range volumeRange(int channel) const {
        Range range;
        const uint16_t value = static_cast<uint16_t>((0x02 << 8) | channel);
        if (uac == 1) {
            uint8_t lo[2] = {0, 0}, hi[2] = {0, 0}, res[2] = {0, 1};
            const int a = ctrlIn(0x82, value, fuIndex(), lo, 2);
            const int b = ctrlIn(0x83, value, fuIndex(), hi, 2);
            const int c = ctrlIn(0x84, value, fuIndex(), res, 2);
            if (a == 2 && b == 2) {
                range.min = static_cast<int16_t>(lo[0] | (lo[1] << 8));
                range.max = static_cast<int16_t>(hi[0] | (hi[1] << 8));
                range.res = c == 2 ? static_cast<int16_t>(res[0] | (res[1] << 8)) : 256;
                range.valid = true;
            }
        } else {
            uint8_t data[2 + 6 * 8];
            memset(data, 0, sizeof data);
            const int r = ctrlIn(0x02, value, fuIndex(), data, sizeof data);
            if (r >= 8) {
                const int count = data[0] | (data[1] << 8);
                if (count >= 1) {
                    range.min = static_cast<int16_t>(data[2] | (data[3] << 8));
                    range.max = static_cast<int16_t>(data[4] | (data[5] << 8));
                    range.res = static_cast<int16_t>(data[6] | (data[7] << 8));
                    for (int i = 1; i < count && 2 + i * 6 + 5 < r; i++) {
                        const auto lo = static_cast<int16_t>(data[2 + i * 6] | (data[3 + i * 6] << 8));
                        const auto hi = static_cast<int16_t>(data[4 + i * 6] | (data[5 + i * 6] << 8));
                        range.min = std::min(range.min, lo);
                        range.max = std::max(range.max, hi);
                    }
                    range.valid = true;
                }
            }
        }
        if (range.res <= 0) range.res = 256;
        if (range.valid && range.min >= range.max) range.valid = false;
        return range;
    }

    // ---- descriptors ------------------------------------------------------------------

    void parseControl(const libusb_config_descriptor *config) {
        struct Unit { int id; int source; bool master; bool channels; int count; };
        std::vector<Unit> units;
        std::vector<int> clocks;
        int streamingInput = -1;
        int outputSource = -1;
        int inputClock = -1;
        int selectorFirstPin = -1;

        for (int i = 0; i < config->bNumInterfaces; i++) {
            for (int j = 0; j < config->interface[i].num_altsetting; j++) {
                const libusb_interface_descriptor *alt = &config->interface[i].altsetting[j];
                if (alt->bInterfaceClass != 1 || alt->bInterfaceSubClass != 1) continue;
                acIface = alt->bInterfaceNumber;
                const uint8_t *x = alt->extra;
                const int n = alt->extra_length;
                for (int pos = 0; pos + 2 < n;) {
                    const int len = x[pos];
                    if (len < 3 || pos + len > n) break;
                    if (x[pos + 1] == 0x24) {
                        const int subtype = x[pos + 2];
                        if (subtype == 0x01 && len >= 5) {
                            uac = (x[pos + 4] == 0x02) ? 2 : 1;
                        } else if (subtype == 0x02 && len >= 8) {
                            const int type = x[pos + 4] | (x[pos + 5] << 8);
                            if (type == 0x0101 && streamingInput == -1) {
                                streamingInput = x[pos + 3];
                                if (uac == 2 && len >= 9) inputClock = x[pos + 7];
                            }
                        } else if (subtype == 0x03 && len >= 9) {
                            const int type = x[pos + 4] | (x[pos + 5] << 8);
                            if (type != 0x0101 && outputSource == -1) outputSource = x[pos + 7];
                        } else if (subtype == 0x06 && len >= 6) {
                            Unit unit{x[pos + 3], x[pos + 4], false, false, 0};
                            if (uac == 1) {
                                const int size = std::max(1, static_cast<int>(x[pos + 5]));
                                unit.count = std::max(0, (len - 7) / size - 1);
                                unit.master = pos + 6 < pos + len && (x[pos + 6] & 0x02);
                                unit.channels = unit.count >= 1 && pos + 6 + size < pos + len && (x[pos + 6 + size] & 0x02);
                            } else {
                                unit.count = std::max(0, (len - 6) / 4 - 1);
                                unit.master = pos + 5 < pos + len && (x[pos + 5] & 0x0C);
                                unit.channels = unit.count >= 1 && pos + 9 < pos + len && (x[pos + 9] & 0x0C);
                            }
                            units.push_back(unit);
                        } else if (subtype == 0x0A && uac == 2) {
                            clocks.push_back(x[pos + 3]);
                        } else if (subtype == 0x0B && uac == 2 && len >= 6) {
                            if (clockSelectorId == -1) {
                                clockSelectorId = x[pos + 3];
                                if (x[pos + 4] >= 1) selectorFirstPin = x[pos + 5];
                            }
                        }
                    }
                    pos += len;
                }
            }
        }

        if (!units.empty()) {
            Unit chosen = units[0];
            for (const Unit &unit : units) {
                if (unit.id == outputSource || unit.source == streamingInput) {
                    chosen = unit;
                    break;
                }
            }
            fuId = chosen.id;
            fuMaster = chosen.master;
            fuChannels = chosen.channels;
            fuChannelCount = chosen.count;
        }
        if (uac == 2 && !clocks.empty()) {
            int wanted = inputClock;
            if (wanted == clockSelectorId && selectorFirstPin != -1) wanted = selectorFirstPin;
            clockId = clocks[0];
            for (int id : clocks) {
                if (id == wanted) clockId = id;
            }
        }
        note("UAC%d, управление: интерфейс %d, регулятор %d (общий %d, каналы %d x%d), часы %d, выбор часов %d",
             uac, acIface, fuId, fuMaster, fuChannels, fuChannelCount, clockId, clockSelectorId);
    }

    void parseStreaming(const libusb_config_descriptor *config) {
        const bool high = speed >= LIBUSB_SPEED_HIGH || (speed == LIBUSB_SPEED_UNKNOWN && uac == 2);
        for (int i = 0; i < config->bNumInterfaces; i++) {
            for (int j = 0; j < config->interface[i].num_altsetting; j++) {
                const libusb_interface_descriptor *d = &config->interface[i].altsetting[j];
                if (d->bInterfaceClass != 1 || d->bInterfaceSubClass != 2 || d->bNumEndpoints == 0) continue;
                Alt alt;
                alt.iface = d->bInterfaceNumber;
                alt.alt = d->bAlternateSetting;
                bool pcm = false;
                bool typeOne = false;
                const uint8_t *x = d->extra;
                const int n = d->extra_length;
                for (int pos = 0; pos + 2 < n;) {
                    const int len = x[pos];
                    if (len < 3 || pos + len > n) break;
                    if (x[pos + 1] == 0x24) {
                        const int subtype = x[pos + 2];
                        if (subtype == 0x01) {
                            if (uac == 1 && len >= 7) {
                                pcm = (x[pos + 5] | (x[pos + 6] << 8)) == 0x0001;
                            } else if (uac == 2 && len >= 11) {
                                pcm = (x[pos + 6] & 0x01) != 0 && x[pos + 5] == 0x01;
                                alt.channels = x[pos + 10];
                            }
                        } else if (subtype == 0x02 && len >= 6 && x[pos + 3] == 0x01) {
                            typeOne = true;
                            if (uac == 1 && len >= 8) {
                                alt.channels = x[pos + 4];
                                alt.subframe = x[pos + 5];
                                alt.bits = x[pos + 6];
                                const int count = x[pos + 7];
                                if (count == 0 && len >= 14) {
                                    alt.minRate = x[pos + 8] | (x[pos + 9] << 8) | (x[pos + 10] << 16);
                                    alt.maxRate = x[pos + 11] | (x[pos + 12] << 8) | (x[pos + 13] << 16);
                                } else {
                                    for (int r = 0; r < count && pos + 8 + r * 3 + 2 < pos + len; r++) {
                                        const int at = pos + 8 + r * 3;
                                        alt.rates.push_back(x[at] | (x[at + 1] << 8) | (x[at + 2] << 16));
                                    }
                                }
                            } else if (uac == 2) {
                                alt.subframe = x[pos + 4];
                                alt.bits = x[pos + 5];
                            }
                        }
                    }
                    pos += len;
                }
                if (!pcm || !typeOne || alt.subframe < 2 || alt.subframe > 4 || alt.channels < 1) continue;
                if (alt.bits <= 0 || alt.bits > alt.subframe * 8) alt.bits = alt.subframe * 8;

                uint8_t sync = 0;
                for (int k = 0; k < d->bNumEndpoints; k++) {
                    const libusb_endpoint_descriptor &ep = d->endpoint[k];
                    if ((ep.bEndpointAddress & 0x80) == 0 && (ep.bmAttributes & 0x03) == 0x01) {
                        alt.ep = ep.bEndpointAddress;
                        alt.maxPacket = (ep.wMaxPacketSize & 0x07FF) * (1 + ((ep.wMaxPacketSize >> 11) & 0x03));
                        alt.sync = (ep.bmAttributes >> 2) & 0x03;
                        alt.interval = std::max(1, std::min(4, static_cast<int>(ep.bInterval)));
                        sync = ep.bSynchAddress;
                        // UAC1 says in its endpoint descriptor whether the rate can be set.
                        if (uac == 1) {
                            alt.rateControl = false;
                            for (int pos = 0; pos + 3 < ep.extra_length;) {
                                const int len = ep.extra[pos];
                                if (len < 3) break;
                                if (ep.extra[pos + 1] == 0x25 && ep.extra[pos + 2] == 0x01 && len >= 4) {
                                    alt.rateControl = (ep.extra[pos + 3] & 0x01) != 0;
                                }
                                pos += len;
                            }
                        }
                    }
                }
                for (int k = 0; k < d->bNumEndpoints; k++) {
                    const libusb_endpoint_descriptor &ep = d->endpoint[k];
                    const bool isoIn = (ep.bEndpointAddress & 0x80) != 0 && (ep.bmAttributes & 0x03) == 0x01;
                    const bool feedback = (sync != 0 && ep.bEndpointAddress == sync) || ((ep.bmAttributes >> 4) & 0x03) == 0x01;
                    const int size = ep.wMaxPacketSize & 0x07FF;
                    if (isoIn && feedback && size >= 3 && size <= 8) {
                        alt.feedbackEp = ep.bEndpointAddress;
                        alt.feedbackMax = size;
                    }
                }
                if (alt.ep == 0 || alt.maxPacket <= 0) continue;
                if (!high) alt.interval = 1;
                alts.push_back(alt);
                note("вариант %d/%d: %d бит в %d байтах, %d кан., пакет %d, синхр. %d, обратная связь 0x%02X, частот %zu (%u-%u)",
                     alt.iface, alt.alt, alt.bits, alt.subframe, alt.channels, alt.maxPacket, alt.sync,
                     alt.feedbackEp, alt.rates.size(), alt.minRate, alt.maxRate);
            }
        }
    }

    void readClockRates() {
        if (uac != 2 || clockId < 0) return;
        uint8_t data[2 + 12 * 16];
        memset(data, 0, sizeof data);
        const uint16_t index = static_cast<uint16_t>((clockId << 8) | acIface);
        int r = ctrlIn(0x02, 0x0100, index, data, sizeof data);
        if (r < 2) {
            // Some DACs only answer when asked for the exact length.
            uint8_t head[2] = {0, 0};
            if (ctrlIn(0x02, 0x0100, index, head, 2) == 2) {
                const int count = head[0] | (head[1] << 8);
                const int wanted = std::min(static_cast<int>(sizeof data), 2 + 12 * count);
                r = ctrlIn(0x02, 0x0100, index, data, static_cast<uint16_t>(wanted));
            }
        }
        if (r < 14) {
            note("частоты часов не прочитаны (%d)", r);
            return;
        }
        const int count = data[0] | (data[1] << 8);
        for (int i = 0; i < count && 2 + i * 12 + 11 < r; i++) {
            const uint8_t *e = data + 2 + i * 12;
            const uint32_t lo = e[0] | (e[1] << 8) | (e[2] << 16) | (static_cast<uint32_t>(e[3]) << 24);
            const uint32_t hi = e[4] | (e[5] << 8) | (e[6] << 16) | (static_cast<uint32_t>(e[7]) << 24);
            if (lo == hi) {
                clockRates.push_back(lo);
            } else {
                for (uint32_t rate : kCommonRates) {
                    if (rate >= lo && rate <= hi) clockRates.push_back(rate);
                }
            }
        }
        std::sort(clockRates.begin(), clockRates.end());
        clockRates.erase(std::unique(clockRates.begin(), clockRates.end()), clockRates.end());
    }

    bool supports(const Alt &alt, uint32_t wanted) const {
        if (uac == 2) {
            if (clockRates.empty()) return std::find(std::begin(kCommonRates), std::begin(kCommonRates) + 6, wanted) != std::begin(kCommonRates) + 6;
            return std::find(clockRates.begin(), clockRates.end(), wanted) != clockRates.end();
        }
        if (!alt.rates.empty()) return std::find(alt.rates.begin(), alt.rates.end(), wanted) != alt.rates.end();
        return alt.minRate > 0 && wanted >= alt.minRate && wanted <= alt.maxRate;
    }

    std::vector<uint32_t> allRates() const {
        std::vector<uint32_t> result;
        for (const Alt &alt : alts) {
            for (uint32_t rate : kCommonRates) {
                if (supports(alt, rate)) result.push_back(rate);
            }
            for (uint32_t rate : alt.rates) result.push_back(rate);
        }
        std::sort(result.begin(), result.end());
        result.erase(std::unique(result.begin(), result.end()), result.end());
        return result;
    }

    /** The deepest stereo setting that takes this rate; the DAC gets the most bits we can give. */
    const Alt *choose(uint32_t wanted, int channels) const {
        const Alt *best = nullptr;
        auto score = [&](const Alt &alt) {
            const int fit = alt.channels == std::max(2, std::min(channels, 2)) ? 1000 : (alt.channels >= 2 ? 500 : 0);
            return fit + alt.bits * 4 - alt.subframe;
        };
        for (const Alt &alt : alts) {
            if (!supports(alt, wanted)) continue;
            if (alt.maxPacket / (alt.subframe * alt.channels) < static_cast<int>(wanted / 1000) + 1 && speed < LIBUSB_SPEED_HIGH) continue;
            if (best == nullptr || score(alt) > score(*best)) best = &alt;
        }
        return best;
    }

    // ---- open and close ---------------------------------------------------------------

    bool claim(const libusb_config_descriptor *config) {
        libusb_set_auto_detach_kernel_driver(handle, 1);
        for (int i = 0; i < config->bNumInterfaces; i++) {
            const libusb_interface_descriptor *d = &config->interface[i].altsetting[0];
            if (d->bInterfaceClass != 1) continue;
            int number = d->bInterfaceNumber;
            if (std::find(claimed.begin(), claimed.end(), number) != claimed.end()) continue;
            const int detached = libusb_detach_kernel_driver(handle, number);
            int r = libusb_claim_interface(handle, number);
            if (r == LIBUSB_ERROR_BUSY) {
                ioctl(fd, USBDEVFS_RELEASEINTERFACE, &number);
                r = libusb_claim_interface(handle, number);
                if (r == LIBUSB_ERROR_BUSY) {
                    usbdevfs_disconnect_claim dc{};
                    dc.interface = static_cast<unsigned int>(number);
                    ioctl(fd, USBDEVFS_DISCONNECT_CLAIM, &dc);
                    r = libusb_claim_interface(handle, number);
                }
            }
            note("интерфейс %d: отцепить %s, занять %s", number, outcome(detached), outcome(r));
            if (r == 0) claimed.push_back(number);
        }
        return std::find(claimed.begin(), claimed.end(), acIface) != claimed.end() || acIface < 0;
    }

    bool open(int descriptor) {
        fd = descriptor;
        libusb_init_option options[] = {{LIBUSB_OPTION_NO_DEVICE_DISCOVERY, {0}}};
        int r = libusb_init_context(&ctx, options, 1);
        if (r != 0) {
            note("libusb не запустился: %s", libusb_error_name(r));
            return false;
        }
        r = libusb_wrap_sys_device(ctx, static_cast<intptr_t>(fd), &handle);
        if (r != 0 || handle == nullptr) {
            note("устройство не открылось: %s", libusb_error_name(r));
            return false;
        }
        libusb_device *device = libusb_get_device(handle);
        speed = libusb_get_device_speed(device);
        libusb_config_descriptor *config = nullptr;
        if (libusb_get_active_config_descriptor(device, &config) != 0 &&
            libusb_get_config_descriptor(device, 0, &config) != 0) {
            note("нет описания конфигурации");
            return false;
        }
        note("скорость USB %d", speed);
        parseControl(config);
        parseStreaming(config);
        const bool ok = claim(config);
        libusb_free_config_descriptor(config);
        if (alts.empty()) {
            note("нет вариантов вывода PCM");
            return false;
        }
        if (!ok) note("интерфейс управления не занят: громкость и частота могут не работать");

        if (uac == 2 && clockSelectorId >= 0) {
            uint8_t pin = 1;
            ctrlOut(0x01, 0x0100, static_cast<uint16_t>((clockSelectorId << 8) | acIface), &pin, 1);
        }
        readClockRates();
        if (fuId >= 0) {
            if (fuMaster) masterRange = volumeRange(0);
            if (fuChannels) channelRange = volumeRange(1);
            note("громкость ЦАПа: общий %d..%d шаг %d (%d), каналы %d..%d шаг %d (%d)",
                 masterRange.min, masterRange.max, masterRange.res, masterRange.valid,
                 channelRange.min, channelRange.max, channelRange.res, channelRange.valid);
            // Read only: the DAC's own volume stays as the user or Android left it.
            int16_t now = 0;
            if (fuChannels && readVolume(1, now)) note("громкость ЦАПа сейчас %.1f дБ (не меняется)", now / 256.0);
            else if (fuMaster && readVolume(0, now)) note("громкость ЦАПа сейчас %.1f дБ (не меняется)", now / 256.0);
        }
        eventsRun = true;
        events = std::thread([this] { eventLoop(); });
        return true;
    }

    void eventLoop() {
        // Not every phone lets an app use real-time scheduling; the audio priority is the fallback.
        sched_param param{};
        param.sched_priority = 2;
        if (pthread_setschedparam(pthread_self(), SCHED_FIFO, &param) != 0) {
            const int r = setpriority(PRIO_PROCESS, static_cast<id_t>(syscall(SYS_gettid)), -19);
            note("поток USB: обычное расписание, приоритет %s", r == 0 ? "звуковой" : "обычный");
        } else {
            note("поток USB: реальное время");
        }
        while (eventsRun.load()) {
            timeval tv{0, 100000};
            libusb_handle_events_timeout_completed(ctx, &tv, nullptr);
        }
    }

    void close() {
        stopStream();
        if (eventsRun.exchange(false)) {
            if (ctx != nullptr) libusb_interrupt_event_handler(ctx);
            if (events.joinable()) events.join();
        }
        if (handle != nullptr) {
            giveBack();
            libusb_close(handle);
            handle = nullptr;
        }
        if (ctx != nullptr) {
            libusb_exit(ctx);
            ctx = nullptr;
        }
        note("ЦАП отдан Android");
    }

    /**
     * Hands the interfaces back to Android's own driver. Android's driver binds to the control
     * interface and takes the streaming ones from there, so every interface is let go first
     * and only then is the driver put back, control interface first. Putting it back on the
     * control interface while the streaming ones were still ours left Android a sound card
     * with no output: other apps played nothing or hung.
     */
    void giveBack() {
        libusb_set_auto_detach_kernel_driver(handle, 0);
        if (haveCur) libusb_set_interface_alt_setting(handle, cur.iface, 0);
        for (int number : claimed) libusb_release_interface(handle, number);
        std::vector<int> order = claimed;
        std::stable_sort(order.begin(), order.end(), [this](int a, int b) { return (a == acIface) > (b == acIface); });
        std::string result;
        for (int number : order) {
            const int r = libusb_attach_kernel_driver(handle, number);
            const int active = libusb_kernel_driver_active(handle, number);
            char part[96];
            snprintf(part, sizeof part, "%s%d: %s (%s)", result.empty() ? "" : ", ", number,
                     active == 1 ? "у Android" : "свободен", r == 0 ? "вернул" : libusb_error_name(r));
            result += part;
        }
        claimed.clear();
        note("интерфейсы отданы Android: %s", result.c_str());
    }

    // ---- rate ---------------------------------------------------------------------------

    void setRate(uint32_t wanted) {
        if (uac == 2) {
            if (clockId < 0) return;
            const uint16_t index = static_cast<uint16_t>((clockId << 8) | acIface);
            uint8_t data[4] = {static_cast<uint8_t>(wanted), static_cast<uint8_t>(wanted >> 8),
                               static_cast<uint8_t>(wanted >> 16), static_cast<uint8_t>(wanted >> 24)};
            const int r = ctrlOut(0x01, 0x0100, index, data, 4);
            uint8_t back[4] = {0, 0, 0, 0};
            const int g = ctrlIn(0x01, 0x0100, index, back, 4);
            const uint32_t now = back[0] | (back[1] << 8) | (back[2] << 16) | (static_cast<uint32_t>(back[3]) << 24);
            confirmedRate = g == 4 ? now : 0;
            note("частота часов %u: запись %s, сейчас %u (%d)", wanted, outcome(r), now, g);
        } else {
            if (!cur.rateControl && cur.rates.size() <= 1) return;
            uint8_t data[3] = {static_cast<uint8_t>(wanted), static_cast<uint8_t>(wanted >> 8), static_cast<uint8_t>(wanted >> 16)};
            const int r = libusb_control_transfer(handle, 0x22, 0x01, 0x0100, cur.ep, data, 3, 300);
            uint8_t back[3] = {0, 0, 0};
            const int g = libusb_control_transfer(handle, 0xA2, 0x81, 0x0100, cur.ep, back, 3, 300);
            const uint32_t now = static_cast<uint32_t>(back[0] | (back[1] << 8) | (back[2] << 16));
            confirmedRate = g == 3 ? now : 0;
            note("частота %u: запись %s, сейчас %u (%d)", wanted, outcome(r), now, g);
        }
    }

    // ---- streaming ----------------------------------------------------------------------

    /** Splits the next transfer into packets and fills it from the ring. Event thread only. */
    void fill(Slot *slot) {
        libusb_transfer *t = slot->transfer;
        const uint64_t fb = feedbackQ16.load(std::memory_order_relaxed);
        const uint64_t step = fb != 0 ? fb : nominalQ16;
        int total = 0;
        for (int p = 0; p < t->num_iso_packets; p++) {
            accum += step;
            int frames = static_cast<int>(accum >> 16);
            accum &= 0xFFFF;
            frames = std::min(frames, maxFramesPerPacket);
            packetFrames[p] = frames;
            total += frames;
        }
        const int ch = cur.channels;
        int taken = 0;
        if (playing.load(std::memory_order_acquire)) {
            std::lock_guard<std::mutex> lock(ringLock);
            taken = static_cast<int>(std::min<size_t>(static_cast<size_t>(total), ringCount));
            const size_t first = std::min<size_t>(static_cast<size_t>(taken), ringFrames - ringHead);
            memcpy(scratch.data(), ring.data() + ringHead * ch, first * ch * sizeof(int32_t));
            if (static_cast<size_t>(taken) > first) {
                memcpy(scratch.data() + first * ch, ring.data(), (taken - first) * ch * sizeof(int32_t));
            }
            ringHead = (ringHead + taken) % ringFrames;
            ringCount -= taken;
            if (taken < total && framesWritten.load() > framesPlayed.load() + taken) underruns++;
            // The player did not hand over sound in time: measured until sound comes again.
            const int64_t now = nowNs();
            if (taken < total && framesWritten.load() > 0) {
                if (hungrySinceNs.load() == 0) hungrySinceNs = now;
            } else if (taken > 0 && hungrySinceNs.load() != 0) {
                const int ms = static_cast<int>((now - hungrySinceNs.load()) / 1000000);
                hungrySinceNs = 0;
                if (ms >= 10) {
                    hungerCount++;
                    if (ms > longestHungerMs.load()) longestHungerMs = ms;
                    note("ЦАП %d мс был без звука: плеер не успел подать", ms);
                }
            }
        }
        std::fill(scratch.begin() + taken * ch, scratch.begin() + total * ch, 0);
        pack(scratch.data(), total, slot->buffer);
        for (int p = 0; p < t->num_iso_packets; p++) t->iso_packet_desc[p].length = packetFrames[p] * bytesPerFrame;
        slot->realFrames = taken;
        slot->generation = generation.load();
    }

    /**
     * Writes samples in the DAC's format. A sample that the DAC can take exactly, at unity
     * volume, is copied bit for bit; anything else is scaled and rounded with TPDF dither.
     */
    void pack(const int32_t *src, int frames, uint8_t *dst) {
        const int ch = cur.channels;
        const int sf = cur.subframe;
        const int bits = std::max(8, std::min(32, cur.bits));
        const int shift = 32 - bits;
        const uint32_t lowMask = shift == 0 ? 0u : ((1u << shift) - 1u);
        const double toSteps = std::ldexp(1.0, -shift);
        const int64_t maxQ = (1LL << (bits - 1)) - 1;
        const int64_t minQ = -(1LL << (bits - 1));
        const double target = digitalGain.load(std::memory_order_relaxed) * playerGain.load(std::memory_order_relaxed);
        uint64_t exact = 0;
        uint64_t changed = 0;
        for (int f = 0; f < frames; f++) {
            if (gain != target) {
                gain += (target - gain) * smoothing;
                if (std::fabs(target - gain) < 1e-6) gain = target;
            }
            for (int c = 0; c < ch; c++) {
                const int32_t s = src[f * ch + c];
                uint32_t out;
                if (gain == 0.0 || s == 0) {
                    out = 0;
                    if (s != 0 && gain == target) changed++;
                } else if (gain == 1.0 && (static_cast<uint32_t>(s) & lowMask) == 0) {
                    out = static_cast<uint32_t>(s);
                    if (gain == target) exact++;
                } else {
                    // The short fade-in after a start is not counted: it is no change of the music.
                    if (gain == target) changed++;
                    int64_t q = std::llrint(static_cast<double>(s) * gain * toSteps + dither.next(c));
                    q = std::max(minQ, std::min(maxQ, q));
                    out = static_cast<uint32_t>(static_cast<int32_t>(q)) << shift;
                }
                switch (sf) {
                    case 2:
                        dst[0] = static_cast<uint8_t>(out >> 16);
                        dst[1] = static_cast<uint8_t>(out >> 24);
                        break;
                    case 3:
                        dst[0] = static_cast<uint8_t>(out >> 8);
                        dst[1] = static_cast<uint8_t>(out >> 16);
                        dst[2] = static_cast<uint8_t>(out >> 24);
                        break;
                    default:
                        dst[0] = static_cast<uint8_t>(out);
                        dst[1] = static_cast<uint8_t>(out >> 8);
                        dst[2] = static_cast<uint8_t>(out >> 16);
                        dst[3] = static_cast<uint8_t>(out >> 24);
                        break;
                }
                dst += sf;
            }
        }
        if (exact != 0) samplesExact += exact;
        if (changed != 0) samplesChanged += changed;
    }

    void takeFeedback(const uint8_t *data, int length) {
        if (length < 3) return;
        uint64_t raw = data[0] | (data[1] << 8) | (static_cast<uint32_t>(data[2]) << 16);
        if (length >= 4) raw |= static_cast<uint64_t>(data[3]) << 24;
        // Full speed sends 10.14 in three bytes, high speed 16.16 in four; some DACs mix them up.
        const uint64_t candidates[] = {length == 3 ? raw << 2 : raw, raw << 2, raw >> 2, raw};
        for (uint64_t q16 : candidates) {
            if (q16 > nominalQ16 * 95 / 100 && q16 < nominalQ16 * 105 / 100) {
                feedbackQ16.store(q16, std::memory_order_relaxed);
                return;
            }
        }
    }

    bool submit(Slot *slot, std::atomic<int> &counter) {
        counter++;
        const int r = libusb_submit_transfer(slot->transfer);
        if (r != 0) {
            counter--;
            note("передача не отправлена: %s", libusb_error_name(r));
            if (r == LIBUSB_ERROR_NO_DEVICE) dead = true;
            return false;
        }
        return true;
    }

    bool startStream() {
        if (streaming.load()) return true;
        packets = std::max(1, std::min(64, fps / 125));
        bytesPerFrame = cur.subframe * cur.channels;
        maxFramesPerPacket = cur.maxPacket / bytesPerFrame;
        nominalQ16 = (static_cast<uint64_t>(rate) << 16) / static_cast<uint64_t>(fps);
        if (static_cast<int>(nominalQ16 >> 16) + 1 > maxFramesPerPacket) {
            note("частота %u не помещается в пакет %d байт", rate, cur.maxPacket);
            return false;
        }
        accum = 0;
        feedbackQ16 = 0;
        smoothing = 1.0 / (static_cast<double>(rate) * 0.005);
        packetFrames.assign(packets, 0);
        scratch.assign(static_cast<size_t>(packets) * maxFramesPerPacket * cur.channels, 0);
        streaming = true;
        dead = false;
        errorCount = 0;
        for (int i = 0; i < kTransfers; i++) {
            auto *slot = new Slot();
            slot->dac = this;
            slot->transfer = libusb_alloc_transfer(packets);
            slot->buffer = new uint8_t[static_cast<size_t>(packets) * cur.maxPacket]();
            libusb_fill_iso_transfer(slot->transfer, handle, cur.ep, slot->buffer, packets * cur.maxPacket,
                                     packets, onData, slot, 1000);
            fill(slot);
            slots.push_back(slot);
            if (!submit(slot, activeData)) break;
        }
        if (cur.sync == 1 && cur.feedbackEp != 0) {
            feedbackRun = true;
            for (int i = 0; i < kFeedbackTransfers; i++) {
                auto *slot = new Slot();
                slot->dac = this;
                slot->transfer = libusb_alloc_transfer(packets);
                slot->buffer = new uint8_t[static_cast<size_t>(packets) * cur.feedbackMax]();
                libusb_fill_iso_transfer(slot->transfer, handle, cur.feedbackEp, slot->buffer,
                                         packets * cur.feedbackMax, packets, onFeedback, slot, 1000);
                libusb_set_iso_packet_lengths(slot->transfer, static_cast<unsigned>(cur.feedbackMax));
                feedbackSlots.push_back(slot);
                if (!submit(slot, activeFeedback)) break;
            }
        }
        note("поток: %u Гц, %d бит в %d байтах, %d кан., %d пакетов/с, %d x %d пакетов, обратная связь %s",
             rate, cur.bits, cur.subframe, cur.channels, fps, kTransfers, packets,
             feedbackSlots.empty() ? "нет" : "есть");
        return activeData.load() > 0;
    }

    /**
     * Cancels until every transfer is back. A callback that was already running when
     * [streaming] went false may still send its transfer once more, so cancelling is repeated.
     */
    static void cancelAll(const std::vector<Slot *> &list, std::atomic<int> &counter) {
        for (int i = 0; i < 500 && counter.load() > 0; i++) {
            for (Slot *slot : list) libusb_cancel_transfer(slot->transfer);
            usleep(2000);
        }
    }

    static void freeSlots(std::vector<Slot *> &list) {
        for (Slot *slot : list) {
            libusb_free_transfer(slot->transfer);
            delete[] slot->buffer;
            delete slot;
        }
        list.clear();
    }

    void stopStream() {
        feedbackRun = false;
        if (!streaming.exchange(false) && slots.empty()) return;
        cancelAll(slots, activeData);
        cancelAll(feedbackSlots, activeFeedback);
        if (activeData.load() > 0 || activeFeedback.load() > 0) {
            // Freeing a transfer the kernel still holds would crash; leaking it is the lesser harm.
            note("передачи не вернулись: %d, %d", activeData.load(), activeFeedback.load());
            slots.clear();
            feedbackSlots.clear();
        } else {
            freeSlots(slots);
            freeSlots(feedbackSlots);
        }
        if (handle != nullptr && haveCur && !dead.load()) libusb_set_interface_alt_setting(handle, cur.iface, 0);
    }

    /** Throws away everything queued, in the ring and already on its way to the DAC. */
    void drop() {
        playing = false;
        generation++;
        {
            std::lock_guard<std::mutex> lock(ringLock);
            ringHead = 0;
            ringCount = 0;
        }
        framesPlayed = 0;
        framesWritten = 0;
        lastCompleteNs = 0;
        hungrySinceNs = 0;
        if (!streaming.load() || slots.empty()) return;
        // Cancelled transfers come back without being sent; then they go out again as silence.
        streaming = false;
        cancelAll(slots, activeData);
        if (activeData.load() > 0) {
            note("сброс: передачи не вернулись (%d)", activeData.load());
            streaming = true;
            return;
        }
        streaming = true;
        for (Slot *slot : slots) {
            fill(slot);
            slot->realFrames = 0;
            if (!submit(slot, activeData)) break;
        }
    }

    int start(uint32_t wanted, int channels) {
        const Alt *best = choose(wanted, channels);
        if (best == nullptr) {
            note("частота %u не поддерживается", wanted);
            return -1;
        }
        if (streaming.load() && haveCur && rate == wanted && cur.iface == best->iface && cur.alt == best->alt) {
            drop();
            return cur.bits;
        }
        stopStream();
        cur = *best;
        haveCur = true;
        rate = wanted;
        const bool high = speed >= LIBUSB_SPEED_HIGH || (speed == LIBUSB_SPEED_UNKNOWN && uac == 2);
        fps = high ? (8000 >> (cur.interval - 1)) : 1000;
        libusb_set_interface_alt_setting(handle, cur.iface, 0);
        if (uac == 2) setRate(wanted);
        int r = libusb_set_interface_alt_setting(handle, cur.iface, cur.alt);
        if (r != 0) {
            usleep(30000);
            r = libusb_set_interface_alt_setting(handle, cur.iface, cur.alt);
        }
        note("вариант %d/%d: %s", cur.iface, cur.alt, outcome(r));
        if (r != 0) {
            haveCur = false;
            return -2;
        }
        if (uac == 1) setRate(wanted);
        usleep(20000);
        {
            std::lock_guard<std::mutex> lock(ringLock);
            ringFrames = static_cast<size_t>(rate * kRingSeconds);
            ring.assign(ringFrames * cur.channels, 0);
            ringHead = 0;
            ringCount = 0;
        }
        framesPlayed = 0;
        framesWritten = 0;
        lastCompleteNs = 0;
        hungrySinceNs = 0;
        lastAnswerNs = 0;
        generation++;
        playing = false;
        // The DAC may reset its volume with the new setting, so it is set again before any sound.
        if (volumeKnown) applyVolume(lastDb);
        if (!startStream()) {
            stopStream();
            return -3;
        }
        return cur.bits;
    }

    /** Starts the stream again after a standby, keeping what waits in the ring. */
    bool resume() {
        if (streaming.load()) return true;
        if (!haveCur || handle == nullptr || dead.load()) return false;
        libusb_set_interface_alt_setting(handle, cur.iface, 0);
        if (uac == 2) setRate(rate);
        const int r = libusb_set_interface_alt_setting(handle, cur.iface, cur.alt);
        note("снова вариант %d/%d: %s", cur.iface, cur.alt, outcome(r));
        if (r != 0) return false;
        if (uac == 1) setRate(rate);
        if (volumeKnown) applyVolume(lastDb);
        return startStream();
    }

    void standby() {
        if (!streaming.load()) return;
        playing = false;
        stopStream();
        note("поток остановлен на паузе");
    }

    int write(const uint8_t *data, int length, int format, int inChannels) {
        if (inChannels == 0) inChannels = cur.channels;  // samples from takeUnplayed()
        if (ringFrames == 0 || inChannels <= 0) return 0;
        int bytes = 1;
        switch (format) {
            case kFormat8: bytes = 1; break;
            case kFormat16: bytes = 2; break;
            case kFormat24: bytes = 3; break;
            default: bytes = 4; break;
        }
        const int frameBytes = bytes * inChannels;
        const int ch = cur.channels;
        std::lock_guard<std::mutex> lock(ringLock);
        const int frames = std::min(length / frameBytes, static_cast<int>(ringFrames - ringCount));
        size_t at = (ringHead + ringCount) % ringFrames;
        for (int f = 0; f < frames; f++) {
            const uint8_t *in = data + static_cast<size_t>(f) * frameBytes;
            int32_t *out = ring.data() + at * ch;
            for (int c = 0; c < ch; c++) {
                const int source = std::min(c, inChannels - 1);
                const uint8_t *s = in + source * bytes;
                int32_t v;
                switch (format) {
                    case kFormat8:
                        v = static_cast<int32_t>(static_cast<uint32_t>(s[0] ^ 0x80) << 24);
                        break;
                    case kFormat16:
                        v = static_cast<int32_t>(static_cast<uint32_t>(s[0] | (s[1] << 8)) << 16);
                        break;
                    case kFormat24:
                        v = static_cast<int32_t>((static_cast<uint32_t>(s[0]) << 8) | (static_cast<uint32_t>(s[1]) << 16) |
                                                 (static_cast<uint32_t>(s[2]) << 24));
                        break;
                    case kFormat32:
                        memcpy(&v, s, 4);
                        break;
                    default: {
                        float x;
                        memcpy(&x, s, 4);
                        const double scaled = static_cast<double>(x) * 2147483648.0;
                        if (!(scaled == scaled)) v = 0;
                        else if (scaled >= 2147483647.0) v = 2147483647;
                        else if (scaled <= -2147483648.0) v = INT32_MIN;
                        else v = static_cast<int32_t>(std::lrint(scaled));
                        break;
                    }
                }
                out[c] = v;
            }
            at = at + 1 == ringFrames ? 0 : at + 1;
        }
        ringCount += frames;
        framesWritten += frames;
        return frames * frameBytes;
    }

    int64_t position() const {
        int64_t played = framesPlayed.load();
        const int64_t last = lastCompleteNs.load();
        if (playing.load() && streaming.load() && last > 0 && rate > 0) {
            const int64_t extra = (nowNs() - last) * static_cast<int64_t>(rate) / 1000000000LL;
            played += std::min<int64_t>(extra, static_cast<int64_t>(rate) * packets / std::max(1, fps));
        }
        return std::min(played, framesWritten.load());
    }

    // ---- volume -------------------------------------------------------------------------

    /**
     * Sets the loudness to [db] (0 is full scale) by scaling the samples, with TPDF dither.
     * The DAC's own volume control is never written. At 0 dB the samples go out untouched.
     */
    int applyVolume(double db) {
        lastDb = db;
        volumeKnown = true;
        if (!(db > -120.0)) {
            digitalGain = 0.0;
            untouched = false;
            return 0;
        }
        const double digitalDb = std::min(0.0, db);
        digitalGain = std::fabs(digitalDb) < 0.01 ? 1.0 : std::pow(10.0, digitalDb / 20.0);
        untouched = std::fabs(digitalDb) < 0.01;
        return untouched.load() ? 2 : 1;
    }

    /** Takes out what waits in the ring, not yet played, so that it can go into a later stream. */
    std::vector<int32_t> takeUnplayed() {
        std::lock_guard<std::mutex> lock(ringLock);
        std::vector<int32_t> out(ringCount * cur.channels);
        for (size_t f = 0; f < ringCount; f++) {
            const size_t at = (ringHead + f) % ringFrames;
            memcpy(out.data() + f * cur.channels, ring.data() + at * cur.channels, cur.channels * sizeof(int32_t));
        }
        ringHead = 0;
        ringCount = 0;
        return out;
    }
};

void LIBUSB_CALL onData(libusb_transfer *transfer) {
    auto *slot = static_cast<Slot *>(transfer->user_data);
    Dac *dac = slot->dac;
    if (transfer->status == LIBUSB_TRANSFER_NO_DEVICE) {
        if (!dac->dead.exchange(true)) note("ЦАП пропал");
        dac->activeData--;
        return;
    }
    if (transfer->status == LIBUSB_TRANSFER_CANCELLED || !dac->streaming.load()) {
        dac->activeData--;
        return;
    }
    if (transfer->status == LIBUSB_TRANSFER_COMPLETED) {
        uint64_t bad = 0;
        for (int p = 0; p < transfer->num_iso_packets; p++) {
            if (transfer->iso_packet_desc[p].status != LIBUSB_TRANSFER_COMPLETED) bad++;
        }
        dac->packetsSent += static_cast<uint64_t>(transfer->num_iso_packets) - bad;
        if (bad != 0) dac->packetErrors += bad;
    } else {
        dac->transferErrors++;
    }
    if (transfer->status != LIBUSB_TRANSFER_COMPLETED) {
        const int64_t now = nowNs();
        if (now - dac->errorWindowNs > 100000000LL) {
            dac->errorWindowNs = now;
            dac->errorCount = 0;
        }
        if (++dac->errorCount > 50) {
            if (!dac->dead.exchange(true)) note("слишком много ошибок передачи (%d), поток остановлен", transfer->status);
            dac->activeData--;
            return;
        }
    }
    {
        const int64_t now = nowNs();
        if (dac->lastAnswerNs != 0) {
            const int ms = static_cast<int>((now - dac->lastAnswerNs) / 1000000);
            if (ms > dac->longestAnswerMs.load()) dac->longestAnswerMs = ms;
            if (ms >= 60) note("USB ответил через %d мс (обычно 8)", ms);
        }
        dac->lastAnswerNs = now;
    }
    if (slot->realFrames > 0 && slot->generation == dac->generation.load()) {
        dac->framesPlayed += slot->realFrames;
        dac->lastCompleteNs = nowNs();
    }
    dac->fill(slot);
    const int r = libusb_submit_transfer(transfer);
    if (r != 0) {
        if (r == LIBUSB_ERROR_NO_DEVICE) dac->dead = true;
        note("передача не отправлена снова: %s", libusb_error_name(r));
        dac->activeData--;
    }
}

void LIBUSB_CALL onFeedback(libusb_transfer *transfer) {
    auto *slot = static_cast<Slot *>(transfer->user_data);
    Dac *dac = slot->dac;
    if (transfer->status == LIBUSB_TRANSFER_NO_DEVICE || transfer->status == LIBUSB_TRANSFER_CANCELLED ||
        !dac->feedbackRun.load()) {
        dac->activeFeedback--;
        return;
    }
    if (transfer->status == LIBUSB_TRANSFER_COMPLETED) {
        for (int p = 0; p < transfer->num_iso_packets; p++) {
            const libusb_iso_packet_descriptor &packet = transfer->iso_packet_desc[p];
            if (packet.status == LIBUSB_TRANSFER_COMPLETED && packet.actual_length >= 3) {
                dac->takeFeedback(libusb_get_iso_packet_buffer_simple(transfer, static_cast<unsigned>(p)),
                                  static_cast<int>(packet.actual_length));
            }
        }
    }
    if (libusb_submit_transfer(transfer) != 0) dac->activeFeedback--;
}

Dac *from(jlong handle) { return reinterpret_cast<Dac *>(handle); }

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_dev_stz_usbaudio_NativeDac_open(JNIEnv *, jobject, jint fd) {
    auto *dac = new Dac();
    if (!dac->open(fd)) {
        dac->close();
        delete dac;
        return 0;
    }
    return reinterpret_cast<jlong>(dac);
}

JNIEXPORT void JNICALL Java_dev_stz_usbaudio_NativeDac_close(JNIEnv *, jobject, jlong handle) {
    Dac *dac = from(handle);
    if (dac == nullptr) return;
    dac->close();
    delete dac;
}

JNIEXPORT jstring JNICALL Java_dev_stz_usbaudio_NativeDac_info(JNIEnv *env, jobject, jlong handle) {
    Dac *dac = from(handle);
    char text[256];
    snprintf(text, sizeof text, "UAC%d, USB %s, %zu вариантов, регулятор громкости %s", dac->uac,
             dac->speed >= LIBUSB_SPEED_HIGH ? "2.0 high speed" : "full speed", dac->alts.size(),
             dac->fuId >= 0 ? "есть" : "нет");
    return env->NewStringUTF(text);
}

JNIEXPORT jintArray JNICALL Java_dev_stz_usbaudio_NativeDac_rates(JNIEnv *env, jobject, jlong handle) {
    const std::vector<uint32_t> rates = from(handle)->allRates();
    jintArray result = env->NewIntArray(static_cast<jsize>(rates.size()));
    std::vector<jint> values(rates.begin(), rates.end());
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(values.size()), values.data());
    return result;
}

JNIEXPORT jint JNICALL Java_dev_stz_usbaudio_NativeDac_bitsFor(JNIEnv *, jobject, jlong handle, jint rate, jint channels) {
    const Alt *alt = from(handle)->choose(static_cast<uint32_t>(rate), channels);
    return alt == nullptr ? 0 : alt->bits;
}

JNIEXPORT jint JNICALL Java_dev_stz_usbaudio_NativeDac_start(JNIEnv *, jobject, jlong handle, jint rate, jint channels) {
    return from(handle)->start(static_cast<uint32_t>(rate), channels);
}

JNIEXPORT jboolean JNICALL Java_dev_stz_usbaudio_NativeDac_resume(JNIEnv *, jobject, jlong handle) {
    return from(handle)->resume() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_dev_stz_usbaudio_NativeDac_standby(JNIEnv *, jobject, jlong handle) {
    from(handle)->standby();
}

JNIEXPORT jint JNICALL Java_dev_stz_usbaudio_NativeDac_write(JNIEnv *env, jobject, jlong handle, jobject buffer,
                                                         jint offset, jint length, jint format, jint channels) {
    auto *base = static_cast<uint8_t *>(env->GetDirectBufferAddress(buffer));
    if (base == nullptr) return 0;
    return from(handle)->write(base + offset, length, format, channels);
}

JNIEXPORT void JNICALL Java_dev_stz_usbaudio_NativeDac_setPlaying(JNIEnv *, jobject, jlong handle, jboolean playing) {
    from(handle)->playing = playing == JNI_TRUE;
}

JNIEXPORT void JNICALL Java_dev_stz_usbaudio_NativeDac_drop(JNIEnv *, jobject, jlong handle) {
    from(handle)->drop();
}

JNIEXPORT jlong JNICALL Java_dev_stz_usbaudio_NativeDac_position(JNIEnv *, jobject, jlong handle) {
    return from(handle)->position();
}

JNIEXPORT jint JNICALL Java_dev_stz_usbaudio_NativeDac_bufferFrames(JNIEnv *, jobject, jlong handle) {
    return static_cast<jint>(from(handle)->ringFrames);
}

JNIEXPORT jintArray JNICALL Java_dev_stz_usbaudio_NativeDac_takeUnplayed(JNIEnv *env, jobject, jlong handle) {
    const std::vector<int32_t> samples = from(handle)->takeUnplayed();
    jintArray result = env->NewIntArray(static_cast<jsize>(samples.size()));
    if (result != nullptr && !samples.empty()) {
        env->SetIntArrayRegion(result, 0, static_cast<jsize>(samples.size()), reinterpret_cast<const jint *>(samples.data()));
    }
    return result;
}

JNIEXPORT jint JNICALL Java_dev_stz_usbaudio_NativeDac_setVolume(JNIEnv *, jobject, jlong handle, jdouble db) {
    return from(handle)->applyVolume(db);
}

JNIEXPORT void JNICALL Java_dev_stz_usbaudio_NativeDac_setPlayerGain(JNIEnv *, jobject, jlong handle, jfloat gain) {
    from(handle)->playerGain = std::max(0.0f, std::min(1.0f, gain));
}

JNIEXPORT jint JNICALL Java_dev_stz_usbaudio_NativeDac_state(JNIEnv *, jobject, jlong handle) {
    Dac *dac = from(handle);
    return (dac->streaming.load() ? 1 : 0) | (dac->dead.load() ? 2 : 0) | (dac->untouched.load() ? 4 : 0) |
           (dac->feedbackQ16.load() != 0 ? 8 : 0);
}

JNIEXPORT jstring JNICALL Java_dev_stz_usbaudio_NativeDac_stats(JNIEnv *env, jobject, jlong handle) {
    Dac *dac = from(handle);
    std::string faces;
    for (int number : dac->claimed) faces += (faces.empty() ? "" : ",") + std::to_string(number);
    const uint64_t exact = dac->samplesExact.load();
    const uint64_t changed = dac->samplesChanged.load();
    const double share = exact + changed == 0 ? 0.0 : 100.0 * static_cast<double>(exact) / static_cast<double>(exact + changed);
    const double gainDb = dac->digitalGain.load() > 0.0 ? 20.0 * std::log10(dac->digitalGain.load()) : -INFINITY;
    char text[768];
    snprintf(text, sizeof text,
             "занятые интерфейсы: %s\n"
             "поток: %s, %u Гц, вариант %d/%d, %d бит в ЦАП, %d пакетов/с, синхронизация %s\n"
             "ЦАП подтвердил частоту: %u Гц\n"
             "передано пакетов: %llu, ошибок пакетов: %llu, ошибок передач: %llu, пропусков: %d\n"
             "сэмплов (не тишина): %llu, без изменений: %.2f%%, изменено: %llu\n"
             "громкость плеера: %.1f дБ, сэмплы %s\n"
             "ЦАП оставался без звука: %d раз, дольше всего %d мс; самая долгая задержка USB: %d мс",
             faces.empty() ? "нет" : faces.c_str(), dac->streaming.load() ? "идёт" : "стоит", dac->rate,
             dac->cur.iface, dac->cur.alt, dac->cur.bits, dac->fps,
             dac->feedbackQ16.load() != 0 ? "по обратной связи ЦАПа" : "по частоте шины",
             dac->confirmedRate.load(),
             static_cast<unsigned long long>(dac->packetsSent.load()),
             static_cast<unsigned long long>(dac->packetErrors.load()),
             static_cast<unsigned long long>(dac->transferErrors.load()), dac->underruns.load(),
             static_cast<unsigned long long>(exact + changed), share, static_cast<unsigned long long>(changed),
             gainDb, dac->untouched.load() ? "не меняются (bit-perfect)" : "масштабируются с дизером",
             dac->hungerCount.load(), dac->longestHungerMs.load(), dac->longestAnswerMs.load());
    return env->NewStringUTF(text);
}

JNIEXPORT jint JNICALL Java_dev_stz_usbaudio_NativeDac_underruns(JNIEnv *, jobject, jlong handle) {
    return from(handle)->underruns.load();
}

JNIEXPORT jstring JNICALL Java_dev_stz_usbaudio_NativeDac_log(JNIEnv *env, jobject) {
    std::string text;
    {
        std::lock_guard<std::mutex> lock(gLogLock);
        for (const std::string &line : gLog) {
            text += line;
            text += '\n';
        }
    }
    return env->NewStringUTF(text.c_str());
}

}  // extern "C"
