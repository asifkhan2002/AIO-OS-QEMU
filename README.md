# AIO OS (All in One OS)

AIO OS is an Android **full-system Windows emulator host** powered by **QEMU** (`qemu-system-x86_64`, `qemu-system-i386`, `qemu-system-aarch64`, and `qemu-img`). Users bring their own legally obtained Windows ISO images (Windows 95, 98, XP, Vista, 7, 8, 8.1, 10, 11) and run them in isolated virtual machines without root access.

> **Legal Notice**: AIO OS does **not** bundle, download, or link to Windows ISO images, firmware keys, or product keys. It contains **no** activation bypasses and uses **no** Microsoft logos or branding. Users must supply their own licensed media.

---

## Architectural Analysis: PocketNT vs. AIO OS (QEMU)

We analyzed [everettjf/PocketNT](https://github.com/everettjf/PocketNT/releases) before designing AIO OS:

| Dimension | PocketNT (`everettjf/PocketNT`) | AIO OS (QEMU Full-System) |
|---|---|---|
| Approach | User-mode NT kernel shim on Android | Full-system PC/ARM64 hardware emulation (QEMU TCG / optional KVM) |
| Supported OS | Windows 11 ARM64 apps (plus x64/x86 via Prism) | Full boot of Windows 95, 98, XP, Vista, 7, 8, 8.1, 10, 11 ISOs |
| Speed | Near-native for ARM64 apps | Software emulation (TCG) unless `/dev/kvm` is accessible |
| Isolation | Weak (shares Android process boundaries) | Full virtual machine isolation (virtual disk, BIOS/UEFI, virtual NIC) |
| Legacy OS (95/98/XP) | Not supported | Supported via `qemu-system-i386` + IDE + SeaBIOS |
| Root required | No | No |
| Binary packaging | Native `.so` libraries + `seccomp` syscall hooks | Native QEMU binaries packaged as `libqemu-*.so` in `jniLibs/arm64-v8a/` |

**Key takeaway adopted from PocketNT & Android 10+ constraints**: Keep everything unprivileged, ship native executables inside `jniLibs/arm64-v8a/` with `useLegacyPackaging = true` and `android:extractNativeLibs="true"` so Android extracts them into `nativeLibraryDir` with execute permission (`W^X` forbids executing binaries from app data storage), and target 4KB/16KB page compatibility.

---

## Phase 1 Plan & Risks

### Delivered in this build (Phase 1 Foundation + Core Subsystems)
1. **Project Skeleton & Branding**: `applicationId = com.aistudio.aioos.kqzpxm`, `minSdk = 29`, `arm64-v8a`, adaptive launcher icon, bundled local fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), dark graphite/cyan workstation theme.
2. **Real Host & Native Runtime Diagnostics**: Inspects `nativeLibraryDir` for `libqemu-system-x86_64.so`, `libqemu-system-i386.so`, `libqemu-system-aarch64.so`, `libqemu-img.so`, `libswtpm.so`; probes `/dev/kvm`; reads real RAM, CPU cores, ABIs, and free storage via `ActivityManager` and `StatFs`.
3. **Real QEMU Process Runner & Foreground Service**: `VmForegroundService` (`specialUse` FGS type) launches QEMU binaries directly from `nativeLibraryDir` via `ProcessBuilder` (or optional C++ `posix_spawn` bridge). If binaries are absent, it fails honestly with the exact error and shows instructions to build them via `scripts/build_qemu_android.sh`. No fake boot animations or mock progress bars.
4. **Real ISO9660 / UDF / El Torito Checker**: Streams ISOs via Storage Access Framework (`ParcelFileDescriptor` + `FileChannel`, supporting >4 GB files), reads ISO9660 Primary Volume Descriptor, El Torito Boot Record, UDF anchors, detects Windows signatures (`WIN95`, `WIN98`, `I386`, `NTLDR`, `BOOTMGR`, `SOURCES/INSTALL.WIM`, `SOURCES/INSTALL.ESD`, `EFI/BOOT/BOOTX64.EFI`, `EFI/BOOT/BOOTAA64.EFI`), checks file size vs volume descriptor, supports optional SHA-256 verification, and generates actionable missing/damaged file reports.
5. **Embedded RFB 3.8 (VNC) Client**: Localhost-only (`127.0.0.1`) VNC protocol client supporting handshake, Raw framebuffer decoding to Android `Bitmap`, pointer input (touch-as-mouse), and X11 key events (Ctrl, Alt, Win, F1–F12, physical keyboard).
6. **Windows Profiles & Persistence**: Room database (`AioOsDatabase`) storing VMs, snapshots, and persistent QEMU logs. All 9 Windows profiles are editable and honestly labeled **Experimental** or **Not working** until verified on real hardware.
7. **Localization & Source Export**: Full English and Hindi (`values-hi/strings.xml`) UI with runtime switching, Gradle `packageSourceZip` task generating `AIO_OS_src.zip` (excluding secrets/keystores), and in-app **Download Source Code** button saving to `Downloads` via `MediaStore`.

### Risks & Blockers
- **Prebuilt QEMU `.so` binaries are NOT bundled yet**: This cloud build environment does not include the Android NDK or CMake (`NO_NDK`/`NO_CMAKE`), nor multi-hour cross-compiled QEMU/GLib/Pixman/libslirp artifacts. Until you run `scripts/build_qemu_android.sh` locally and copy the resulting `.so` files into `app/src/main/jniLibs/arm64-v8a/`, clicking **Start VM** or **Create Disk** will display the real missing-binary runtime error.
- **TCG Performance & Thermals**: Software emulation on ARM64 is slow for Windows 7/8/10/11 unless `/dev/kvm` is accessible (most stock Android kernels restrict `/dev/kvm`).
- **Windows 11 Requirements**: Full Windows 11 boot requires UEFI (`OVMF`/`AAVMF`), `swtpm` virtual TPM 2.0, and 4 GB+ free host RAM. Devices with <=6 GB total RAM will trigger a warning.
- **16 KB Page Size (Android 15+)**: Native QEMU `.so` builds must link with `-Wl,-z,max-page-size=16384`.
- **GPLv2 Compliance**: QEMU is licensed under GPLv2. Any distributed APK containing compiled QEMU binaries MUST include corresponding source code (or a written offer) and scripts.
- **No Emulator Testing in Cloud**: APK builds and Robolectric JVM unit tests run here, but real boot testing requires a physical arm64-v8a Android device.

---

## Automated Build via GitHub Actions (Recommended)

Because cross-compiling QEMU (`zlib`, `libffi`, `pcre2`, `glib`, `pixman`, `libslirp`, and `qemu-system-{x86_64,i386,aarch64}` + `qemu-img`) requires a Linux host with Android NDK r27c, this repository includes a complete CI pipeline at **`.github/workflows/build-qemu-android.yml`**.

1. Push your project to GitHub (`main` or `master`, or push a version tag like `v0.2.0`).
2. GitHub Actions automatically runs on `ubuntu-latest`:
   - Caches and cross-compiles the Android `arm64-v8a` dependency sysroot via `scripts/build_qemu_deps_android.sh`.
   - Cross-compiles `libqemu-system-x86_64.so`, `libqemu-system-i386.so`, `libqemu-system-aarch64.so`, and `libqemu-img.so` (16 KB page-size aligned) via `scripts/build_qemu_android.sh`.
   - Bundles SeaBIOS / VGABIOS / NIC firmware ROMs into `app/src/main/assets/firmware/`.
   - Runs unit tests, generates the clean source archive (`AIO_OS_src.zip`), builds `app-debug.apk` with `-PenableNativeBridge=true`, and **verifies all 4 QEMU `.so` binaries are packaged inside the APK**.
3. Open **Actions → latest run → Artifacts** to download:
   - `aio-os-debug-apk` (`app-debug.apk` + `SHA256SUMS.txt`)
   - `qemu-arm64-v8a-jnilibs`
   - `aio-os-source-zip`
4. Pushing a `v*` tag (e.g., `git tag v0.2.0 && git push --tags`) also publishes a **GitHub Release** with all artifacts attached.

---

## Building QEMU & the App Locally

### 1. Build QEMU for `arm64-v8a`
Install Android NDK (r27+), meson, ninja, pkg-config, python3, flex, bison, curl, xz-utils, and git on Linux, then run:

```bash
export ANDROID_NDK_HOME=/path/to/android-sdk/ndk/27.x.xxxxxxx
chmod +x scripts/build_qemu_deps_android.sh scripts/build_qemu_android.sh
./scripts/build_qemu_android.sh
```

This automatically cross-compiles the dependencies, builds QEMU, packages the binaries into `app/src/main/jniLibs/arm64-v8a/`:
- `libqemu-system-x86_64.so`
- `libqemu-system-i386.so`
- `libqemu-system-aarch64.so`
- `libqemu-img.so`

and copies firmware ROMs into `app/src/main/assets/firmware/`.

### 2. Optional Native C++ Bridge & APK
When NDK & CMake are installed locally:
```bash
./gradlew :app:packageSourceZip
./gradlew :app:assembleDebug -PenableNativeBridge=true
```
The reproducible source archive is written to `app/build/generated/assets/packageSourceZip/AIO_OS_src.zip` (excluding `.env`, keystores, `local.properties`, compiled `.so` binaries, and build caches).

