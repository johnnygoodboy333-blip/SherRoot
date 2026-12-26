# Third-party notices

SherRoot v2 bundles the following open-source libraries (downloaded by `build.ps1` into the gitignored `build\deps` folder at build time; no library binaries are committed to this repo):

- **LibADB-Android** by Muntashir Al-Islam — https://github.com/MuntashirAkon/libadb-android
  Dual-licensed under GPL-3.0-or-later **or** Apache License 2.0. SherRoot uses it under the Apache License 2.0 terms. Source: the `MuntashirAkon/libadb-android` repository, tag `3.1.1` (downloaded by `build.ps1`).
- **spake2-java** by Muntashir Al-Islam — https://github.com/MuntashirAkon/spake2-java
  GNU Lesser General Public License v3. You may obtain its source from the upstream repository, tag `3.0.0`; `build.ps1` downloads the published Android AAR from JitPack. Corresponding source is available from that repository under the LGPL-3.0 terms.
- **BouncyCastle** (`bcprov-jdk15to18` 1.87) — https://www.bouncycastle.org/
  Bouncy Castle Licence (MIT-style).
- **Conscrypt** (`conscrypt-android` 2.5.3, from Maven Central) — https://github.com/google/conscrypt
  Apache License 2.0.
- **AndroidX Annotation** 1.9.1 (from Google Maven) — compile-time annotations.
