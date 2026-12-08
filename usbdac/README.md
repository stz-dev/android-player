# usbdac

The USB audio driver that Lucen uses for direct output to a USB DAC: it claims the device
from Android and sends the samples to it over isochronous USB transfers, bypassing the
system mixer.

Based on [libusbdac](https://github.com/ostrichbat2k/libusbdac) v0.3.0 by the libusbdac
Project, licensed under the GNU General Public License v3.0 or later (see `LICENSE`).
This copy is modified; the changes are listed below and marked "Changed for Lucen" in the
code.

Changes from v0.3.0:
- Package renamed from `org.ostrichbat2k.usbdac` to `dev.stz.usbdac`.
- UAC 1.0 devices: volume and mixer ranges are read with GET_MIN/GET_MAX, as UAC 1.0
  defines them. v0.3.0 sent the UAC 2.0 RANGE request to every device, so a UAC 1.0 device
  had no known range and was never used for direct output.
- The volume limit follows Android's media volume curve instead of a share of the device's
  dB range, and the starting level is low on that curve.
- Mixer units are set to unity gain, not their maximum.
- Volume changes made with the volume keys or the app's slider reach the DAC while it plays
  directly.
- The descriptor cache is kept in memory instead of a Room database.
- Unit tests, the native test harness and the publishing setup are not included.
