# NOTICE

**AIO OS** is an independent Android virtualization frontend for user-supplied Windows installation media.

- **No Microsoft Affiliation**: AIO OS is not affiliated with, endorsed by, or sponsored by Microsoft Corporation. Windows, Windows 95/98/XP/Vista/7/8/8.1/10/11 are trademarks of Microsoft Corporation.
- **No OS Images Bundled**: This application contains zero copyrighted operating system binaries, BIOS ROM keys, product keys, or activation bypass tools.
- **Open-Source Engines**: This APK bundles real Android `arm64-v8a` **QEMU 11.1.4** binaries (`libqemu-system-x86_64.so`, `libqemu-system-i386.so`, `libqemu-system-aarch64.so`, `libqemu-img.so`) and firmware ROMs sourced from official GPLv2/LGPL/BSD packages at `packages.termux.dev` / `github.com/termux/termux-packages` (exact versions listed in `app/src/main/jniLibs/arm64-v8a/THIRD_PARTY_PACKAGES.txt`).
- **Source & Rebuild**: Both `scripts/fetch_qemu_termux_arm64.py` and the from-source NDK cross-compile scripts (`scripts/build_qemu_deps_android.sh`, `scripts/build_qemu_android.sh`) are included in the exported source archive (`AIO_OS_src.zip`).

