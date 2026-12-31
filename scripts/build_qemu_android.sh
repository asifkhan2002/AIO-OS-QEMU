#!/usr/bin/env bash
# AIO OS — Cross-compile QEMU (arm64-v8a) for Android 10+ (API 29+)
# Outputs executables renamed as libqemu-*.so inside app/src/main/jniLibs/arm64-v8a/
# so Android extracts them to nativeLibraryDir with execute permission (W^X safe),
# and bundles SeaBIOS/VGABIOS/NIC ROMs into app/src/main/assets/firmware/.
#
# License: QEMU is GPLv2. Keep this script and the matching QEMU source archive
# available with every APK distribution that bundles the compiled binaries.

set -euo pipefail

QEMU_VERSION="${QEMU_VERSION:-v9.1.2}"
API_LEVEL="${API_LEVEL:-29}"
ARCH="arm64-v8a"
HOST_TAG="${HOST_TAG:-linux-x86_64}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
WORK_DIR="${WORK_DIR:-$ROOT_DIR/build-qemu-android}"
PREFIX="$WORK_DIR/sysroot"
CROSS_FILE="$WORK_DIR/android-arm64.meson"
OUT_JNILIBS="$ROOT_DIR/app/src/main/jniLibs/$ARCH"
OUT_FIRMWARE="$ROOT_DIR/app/src/main/assets/firmware"

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "ERROR: Set ANDROID_NDK_HOME to your Android NDK r27+ directory." >&2
  exit 1
fi

TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG"
CC="$TOOLCHAIN/bin/aarch64-linux-android${API_LEVEL}-clang"
CXX="$TOOLCHAIN/bin/aarch64-linux-android${API_LEVEL}-clang++"
AR="$TOOLCHAIN/bin/llvm-ar"
STRIP="$TOOLCHAIN/bin/llvm-strip"
READELF="$TOOLCHAIN/bin/llvm-readelf"

if [[ ! -x "$CC" ]]; then
  echo "ERROR: Compiler not found at $CC" >&2
  exit 1
fi

mkdir -p "$WORK_DIR" "$PREFIX" "$OUT_JNILIBS" "$OUT_FIRMWARE"

# 1. Ensure cross-compiled Android arm64-v8a dependency sysroot exists
if [[ ! -f "$PREFIX/lib/libglib-2.0.a" || ! -f "$PREFIX/lib/libpixman-1.a" || ! -f "$PREFIX/lib/libslirp.a" ]]; then
  echo "==> Sysroot incomplete; running scripts/build_qemu_deps_android.sh"
  ANDROID_NDK_HOME="$ANDROID_NDK_HOME" API_LEVEL="$API_LEVEL" HOST_TAG="$HOST_TAG" WORK_DIR="$WORK_DIR" \
    bash "$ROOT_DIR/scripts/build_qemu_deps_android.sh"
else
  echo "==> Reusing cached sysroot at $PREFIX"
fi

# 2. Fetch QEMU source
QEMU_SRC="$WORK_DIR/qemu-$QEMU_VERSION"
if [[ ! -d "$QEMU_SRC" ]]; then
  echo "==> Cloning QEMU $QEMU_VERSION"
  git clone --depth 1 --branch "$QEMU_VERSION" https://gitlab.com/qemu-project/qemu.git "$QEMU_SRC"
fi

# 3. Configure & compile QEMU softmmu + qemu-img for arm64-v8a (16KB page-size aligned)
BUILD_DIR="$WORK_DIR/qemu-build"
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR"

export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig"
export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig"
export CC CXX AR STRIP
NPROC="$(nproc 2>/dev/null || echo 4)"

pushd "$BUILD_DIR" >/dev/null
"$QEMU_SRC/configure" \
  --cross-prefix="$TOOLCHAIN/bin/aarch64-linux-android${API_LEVEL}-" \
  --host-cc="$(command -v gcc || command -v cc)" \
  --target-list="x86_64-softmmu,i386-softmmu,aarch64-softmmu" \
  --prefix="$PREFIX" \
  --python="$(command -v python3)" \
  --meson="$(command -v meson)" \
  --ninja="$(command -v ninja)" \
  --enable-tcg \
  --enable-slirp \
  --enable-pie \
  --enable-tools \
  --disable-gtk \
  --disable-sdl \
  --disable-curses \
  --disable-docs \
  --disable-tests \
  --disable-guest-agent \
  --disable-libusb \
  --disable-usb-redir \
  --disable-spice \
  --disable-opengl \
  --disable-virglrenderer \
  --disable-dbus-display \
  --disable-vhost-user \
  --disable-werror \
  --extra-ldflags="-Wl,-z,max-page-size=16384 -L$PREFIX/lib -llog -lm -lz" \
  --extra-cflags="-I$PREFIX/include -D__ANDROID_API__=$API_LEVEL -DANDROID -fPIC -O2"

ninja -j"$NPROC" qemu-system-x86_64 qemu-system-i386 qemu-system-aarch64 qemu-img
popd >/dev/null

# 4. Package executables into app/src/main/jniLibs/arm64-v8a/ as libqemu-*.so
echo "==> Packaging binaries into $OUT_JNILIBS"
rm -f "$OUT_JNILIBS/libqemu-"*.so "$OUT_JNILIBS/SHA256SUMS.txt"
REQUIRED_BINS=(qemu-system-x86_64 qemu-system-i386 qemu-system-aarch64 qemu-img)
for bin in "${REQUIRED_BINS[@]}"; do
  SRC_BIN="$BUILD_DIR/$bin"
  DST_SO="$OUT_JNILIBS/lib${bin}.so"
  if [[ ! -f "$SRC_BIN" ]]; then
    echo "ERROR: Expected compiled binary missing: $SRC_BIN" >&2
    exit 1
  fi
  cp "$SRC_BIN" "$DST_SO"
  "$STRIP" --strip-unneeded "$DST_SO" || true
  chmod 0755 "$DST_SO"
  echo "    Installed lib${bin}.so"
  file "$DST_SO" || true
  "$READELF" -d "$DST_SO" | grep NEEDED || true
done

# 5. Copy any non-system shared libs from sysroot (safety net if any dep built shared)
shopt -s nullglob
for solib in "$PREFIX/lib/"*.so*; do
  if [[ -f "$solib" && ! -L "$solib" ]]; then
    base="$(basename "$solib")"
    cp "$solib" "$OUT_JNILIBS/$base"
    "$STRIP" --strip-unneeded "$OUT_JNILIBS/$base" || true
    echo "    Copied runtime dep: $base"
  fi
done
shopt -u nullglob

# 6. Copy essential PC/BIOS/VGA/NIC firmware ROMs for QEMU (-L firmwareDir)
echo "==> Copying firmware ROMs into $OUT_FIRMWARE"
rm -f "$OUT_FIRMWARE"/*
for fw in \
  bios-256k.bin bios.bin bios-microvm.bin \
  vgabios.bin vgabios-stdvga.bin vgabios-cirrus.bin vgabios-qxl.bin vgabios-ramfb.bin vgabios-virtio.bin \
  efi-e1000.rom efi-e1000e.rom efi-rtl8139.rom efi-ne2k_pci.rom efi-virtio.rom \
  pxe-e1000.rom pxe-rtl8139.rom pxe-ne2k_pci.rom \
  kvmvapic.bin linuxboot_dma.bin multiboot_dma.bin; do
  if [[ -f "$QEMU_SRC/pc-bios/$fw" ]]; then
    cp "$QEMU_SRC/pc-bios/$fw" "$OUT_FIRMWARE/$fw"
  elif [[ -f "$BUILD_DIR/pc-bios/$fw" ]]; then
    cp "$BUILD_DIR/pc-bios/$fw" "$OUT_FIRMWARE/$fw"
  fi
done

# 7. Write GPLv2 provenance metadata + SHA-256 checksums
{
  echo "QEMU_VERSION=$QEMU_VERSION"
  echo "QEMU_SOURCE=https://gitlab.com/qemu-project/qemu/-/tree/$QEMU_VERSION"
  echo "LICENSE=GPL-2.0-only"
  echo "ANDROID_API=$API_LEVEL"
  echo "ANDROID_ABI=$ARCH"
  echo "BUILT_UTC=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
} > "$OUT_JNILIBS/QEMU_BUILD_INFO.txt"

(
  cd "$OUT_JNILIBS"
  sha256sum libqemu-*.so > SHA256SUMS.txt
)
cat "$OUT_JNILIBS/SHA256SUMS.txt"

echo "==> Complete! Bundled binaries and firmware are ready for Gradle assembleDebug."
