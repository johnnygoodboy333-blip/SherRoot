# SherRoot

Cleans up the leftovers that root tools and temp files Tiramisu leave on your Quest: the exploit files dropped in `/data/local/tmp` that normal uninstalling doesn't touch, the root manager apps themselves, and known Downloads leftovers.

**v2 works without root.** If Tiramisu/root is patched on your headset, use the built-in Wireless ADB mode instead: SherRoot pairs with the headset's own Wireless Debugging service (you approve the pairing with the port + 6-digit code shown on the headset) and runs the same cleanup commands as the Android `shell` user, who can delete files in `/data/local/tmp`. If root *is* available, SherRoot uses `su` as before.

Cleanup takes about a minute on purpose: progress bar, staged steps (tmp leftovers → root apps → Downloads → verify), and a rainbow gradient cycling on the headset LED the whole time (needs root, or an ADB shell that can write the LED sysfs nodes — best effort, cleanup continues either way).

## Wireless ADB (no root) steps

1. Tap **Open Wireless Debugging**, turn on Wireless debugging, and tap **Pair device with Wi-Fi QR code**.
2. Type the pairing port and 6-digit code shown on the headset into SherRoot, then tap **Pair With Headset**.
3. Tap **Clean Up Headset**. (Go through this once — after that, SherRoot remembers the pairing and just connects.)

No data is sent anywhere off-device: the ADB connection is between SherRoot and your own headset. Reboot the headset afterward to fully clear any in-memory root state.

## What it deletes

- Leftover files in `/data/local/tmp`: `tiramisu`, `.tiramisu`, `.tcmd`, `run-out.txt`, `tiramisu-q2`, `mochi`, `mochi.log`, `q2.log`, `q2root.log`, `frida-server` (then verifies none of them remain)
- Root manager apps: SukiSU Nova, Magisk, SuperSU (Chainfire / noshufou), ClockworkMod Superuser, KingUser, KernelSU, and Tiramisu (`tir.am.isu`)
- Downloads leftovers: `tiramisu.apk`, `gilla_content_hook_embedded.js`, `gilla_content_hook_embedded.txt`, `test.txt`

## Credits / licenses

SherRoot started as a fork of [RandomShitTest/DeRootify](https://github.com/RandomShitTest/DeRootify) (MIT). The wireless ADB mode uses [LibADB-Android](https://github.com/MuntashirAkon/libadb-android) and [spake2-java](https://github.com/MuntashirAkon/spake2-java) by Muntashir Al-Islam (LibADB is dual-licensed GPL-3.0-or-later **or** Apache-2.0 — used here under Apache-2.0; spake2-java is LGPL-3.0), plus BouncyCastle and Conscrypt. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The no-root ADB approach follows the same public mechanism used by other Quest tmp-cleaner tools.

## License

MIT, see [LICENSE](LICENSE).
