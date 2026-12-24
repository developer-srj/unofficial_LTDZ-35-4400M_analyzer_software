# Hardware & USB Support

## Supported Analyzer Boards

This app communicates with **LTDZ 35–4400M** spectrum analyzer boards using the standard `0x8F` ASCII serial protocol at **57,600 baud (8N1)**.

- **Frequency range:** `35 MHz` to `4400 MHz`
- **Protocol step limit:** `< 10 MHz` per step (minimum 438 points for a full 35–4400 MHz sweep)
- **Segmented sweeps:** 100 points per segment for smooth progressive trace drawing
- **Signal Generator note:** RF output works standalone; tracking-source sweeps require **S1** on.

---

## Bundled USB Serial Drivers (No Root Required)

All drivers are built directly into `app/src/main/java/com/srj/ltdz/usb/`:

| Chip Family | Driver File | Common Boards |
| --- | --- | --- |
| **WCH CH340 / CH341 / CH343 / CH9102** | `Ch34xSerialTransport.kt` | Most LTDZ 35–4400M boards |
| **Silicon Labs CP210x** | `Cp210xSerialTransport.kt` | CP2102 / CP2104 USB-UART bridges |
| **FTDI FT232 / FT2232** | `FtdiSerialTransport.kt` | FTDI USB-serial adapters |
| **Prolific PL2303** | `Pl2303SerialTransport.kt` | PL2303 USB-serial cables |
| **USB CDC-ACM** | `CdcAcmSerialTransport.kt` | STM32 Virtual COM Port devices |

---

## Connection Tips

1. Use a known-good **data-capable** USB OTG cable/adapter (charge-only cables will not enumerate).
2. Plug the LTDZ board into the phone before starting a sweep; Android will offer to launch **LTDZ-35-4400M** automatically via `res/xml/device_filter.xml`.
3. If the board stops responding during a sweep, unplug and replug the USB cable, then tap **Refresh ports** in **`SYS`**.
