# usbaudio

Lucen's own USB audio driver. It claims a USB Audio Class 1 or 2 DAC from Android through
libusb and sends the samples to it in isochronous transfers, past Android's mixer: at the
file's sample rate and with all its bits. When the DAC's own volume control works (it reads
back what was written), the samples go out untouched (bit-perfect); otherwise the volume is
applied in 64-bit floating point with TPDF dither.

## Where the code comes from

- The protocol handling (parsing the UAC descriptors, claiming the interfaces, the sample rate,
  clock and volume requests, the TPDF dither generator) follows
  [tsrossa](https://github.com/yukaatsu/tsrossa) by yukaatsu, Apache License 2.0
  (`LICENSE-tsrossa`). `src/main/cpp/usb_dac.cpp` is a new file written for Lucen; the parts
  that follow tsrossa are said so at its top.
- The streaming engine, the ring buffer, the feedback handling, the volume check, the Kotlin
  side and the Media3 bridge (in the app) are Lucen's own.
- [libusb](https://github.com/libusb/libusb) v1.0.30 is fetched at build time and linked in;
  it is licensed under the GNU Lesser General Public License 2.1. Its source is at that tag,
  and this repository's build rebuilds it from there.
