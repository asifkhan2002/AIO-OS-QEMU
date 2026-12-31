# AIO OS (All in One OS): Master Build Prompt

## Role
You are a senior Android + NDK + virtualization engineer. Build a real, working Android app called **AIO OS**. No mock screens, fake progress bars or placeholder "boot" animations. If something cannot work, say so and show the build or runtime error.

## Goal
Users pick their own Windows ISO file (Windows 95, 98, XP, Vista, 7, 8, 8.1, 10, 11), the app checks it, creates a virtual disk, installs Windows and runs it, all inside the app. Windows only, no Linux.

## Platform
- Android 10 (minSdk 29) to the latest stable Android (targetSdk = latest)
- arm64-v8a, no root
- Kotlin, Jetpack Compose, Material 3, C/C++ via NDK
- UI languages: English and Hindi

## Engine
- Use **QEMU** full-system emulation: qemu-system-x86_64, qemu-system-i386, qemu-system-aarch64, and qemu-img.
- Assume TCG (software emulation). Use KVM only if `/dev/kvm` is really accessible.
- Android 10+ blocks executing binaries from app data storage. Ship native binaries in `jniLibs` and run them from `nativeLibraryDir`. Never download executables at runtime.
- Display through an embedded VNC client over a local socket only. Add audio, touch-as-mouse, on-screen keyboard (Ctrl, Alt, Win, F1–F12), physical keyboard/mouse and user-mode networking.
- Run the VM in a foreground service with the correct foreground service type.
- You may study or fork an open-source QEMU Android project (for example Limbo or Vectras VM). Check its license first and keep its notices.

## Supported Windows profiles
Each profile defines architecture, machine type, CPU, RAM, disk size, disk/network/video devices and firmware. All values are editable.

- Windows 95, 98: i386, 64–256 MB RAM, 2–8 GB disk, IDE. The Windows 95 CD is usually not bootable, so ask for the user's boot floppy image.
- Windows XP: i386, 512 MB, 10 GB, IDE
- Windows Vista, 7: x86_64, 2 GB, 25–40 GB
- Windows 8, 8.1, 10: x86_64 (or i386 ISO), 2–3 GB, 32–40 GB
- Windows 11: x86_64 or ARM64, 4 GB, 64 GB, UEFI plus virtual TPM (swtpm). Warn if the phone cannot give enough RAM.

## ISO import and checking
1. Pick the ISO with the Storage Access Framework. Handle files over 4 GB.
2. Verify it is readable and complete: ISO9660/UDF structure, El Torito boot record, size against the volume descriptor.
3. Detect OS, version, edition and architecture from real contents (`sources/install.wim` or `.esd`, `I386`, `WIN98`, EFI boot files). Allow manual override.
4. Show a report listing each **missing or damaged file**, why it matters and how to fix it. Never invent a result.
5. Optional SHA-256 check against a value the user pastes.

## Install flow
Select OS → pick ISO → check report → choose RAM/CPU/disk (safe defaults from phone specs) → check free storage → create qcow2 disk → boot installer → after install, boot from disk. Support resume after app restart, safe shutdown, snapshots, and delete VM.

## Screens
Home (VM cards), New VM wizard, VM display, Settings, Logs (export QEMU log), About and Licenses.

## Source code (SRC folder)
- Keep all code in a clean project with `app/src/`, plus `README.md` with build steps and `scripts/` to build QEMU.
- Add an in-app button **"Download Source Code"** that saves `AIO_OS_src.zip` to the Downloads folder. A Gradle task must generate the zip from the actual build sources, excluding keys and secrets.
- QEMU is GPLv2: include the license and the matching source or scripts for every GPL component.

## Legal
Do not bundle or auto-download Windows or product keys. Users bring their own ISO and license. Do not add activation bypasses. Use no Microsoft logos as app branding.

## How to work
Work in phases. After each, build the APK, list what was tested and what was not, then wait for my OK.
1. Project skeleton, and QEMU running from `nativeLibraryDir` showing a boot screen on a real device
2. Display, input, audio, networking
3. ISO checker and New VM wizard
4. Test Windows 98 and Windows XP installs
5. Windows 95, Vista, 7, 8, 8.1, 10 and 11
6. Source export, Hindi UI, polish, signed release APK

Mark each OS profile in the app as **Tested**, **Experimental** or **Not working** based on real test results.

Start with Phase 1. First show me the plan and the risks.
