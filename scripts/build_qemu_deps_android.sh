#!/usr/bin/env bash
# AIO OS — Cross-compile static Android arm64-v8a dependency sysroot for QEMU
# Builds: zlib, libffi, pcre2, glib, pixman, libslirp
#
# Usage:
#   ANDROID_NDK_HOME=/path/to/ndk/27.x ./scripts/build_qemu_deps_android.sh
#
# All libraries are installed under $WORK_DIR/sysroot and cached by GitHub Actions.

set -euo pipefail

API_LEVEL="${API_LEVEL:-29}"
HOST_TAG="${HOST_TAG:-linux-x86_64}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
WORK_DIR="${WORK_DIR:-$ROOT_DIR/build-qemu-android}"
SRC_DIR="$WORK_DIR/deps-src"
PREFIX="$WORK_DIR/sysroot"

ZLIB_VERSION="${ZLIB_VERSION:-1.3.1}"
LIBFFI_VERSION="${LIBFFI_VERSION:-3.4.6}"
PCRE2_VERSION="${PCRE2_VERSION:-10.44}"
GLIB_VERSION="${GLIB_VERSION:-2.82.4}"
PIXMAN_VERSION="${PIXMAN_VERSION:-0.43.4}"
SLIRP_VERSION="${SLIRP_VERSION:-v4.8.0}"

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "ERROR: Set ANDROID_NDK_HOME to your Android NDK r27+ directory." >&2
  exit 1
fi

TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG"
CC="$TOOLCHAIN/bin/aarch64-linux-android${API_LEVEL}-clang"
CXX="$TOOLCHAIN/bin/aarch64-linux-android${API_LEVEL}-clang++"
AR="$TOOLCHAIN/bin/llvm-ar"
RANLIB="$TOOLCHAIN/bin/llvm-ranlib"
STRIP="$TOOLCHAIN/bin/llvm-strip"
NM="$TOOLCHAIN/bin/llvm-nm"
READELF="$TOOLCHAIN/bin/llvm-readelf"

for tool in "$CC" "$CXX" "$AR" "$RANLIB" "$STRIP"; do
  if [[ ! -x "$tool" ]]; then
    echo "ERROR: Missing NDK tool: $tool" >&2
    exit 1
  fi
done

NPROC="$(nproc 2>/dev/null || echo 4)"
mkdir -p "$WORK_DIR" "$SRC_DIR" "$PREFIX/lib/pkgconfig"

export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig"
export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig"
export CC CXX AR RANLIB STRIP NM READELF
export CFLAGS="-fPIC -O2 -D__ANDROID_API__=$API_LEVEL -I$PREFIX/include"
export CXXFLAGS="$CFLAGS"
export LDFLAGS="-Wl,-z,max-page-size=16384 -L$PREFIX/lib"

# Shared Meson cross-file (reused by build_qemu_android.sh too)
CROSS_FILE="$WORK_DIR/android-arm64.meson"
cat > "$CROSS_FILE" <<EOF
[binaries]
c = '$CC'
cpp = '$CXX'
ar = '$AR'
strip = '$STRIP'
nm = '$NM'
readelf = '$READELF'
pkg-config = 'pkg-config'

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'

[built-in options]
c_args = ['-fPIC', '-O2', '-D__ANDROID_API__=$API_LEVEL', '-I$PREFIX/include']
cpp_args = ['-fPIC', '-O2', '-D__ANDROID_API__=$API_LEVEL', '-I$PREFIX/include']
c_link_args = ['-Wl,-z,max-page-size=16384', '-L$PREFIX/lib']
cpp_link_args = ['-Wl,-z,max-page-size=16384', '-L$PREFIX/lib']

[properties]
needs_exe_wrapper = true
pkg_config_libdir = '$PREFIX/lib/pkgconfig'
EOF

fetch_tar() {
  local url="$1"
  local dest="$2"
  if [[ ! -f "$dest" ]]; then
    echo "==> Downloading $url"
    curl -fsSL --retry 3 -o "$dest" "$url"
  fi
}

# 1. zlib
if [[ ! -f "$PREFIX/lib/libz.a" ]]; then
  echo "==> Building zlib $ZLIB_VERSION"
  fetch_tar "https://zlib.net/zlib-${ZLIB_VERSION}.tar.gz" "$SRC_DIR/zlib-${ZLIB_VERSION}.tar.gz"
  rm -rf "$SRC_DIR/zlib-${ZLIB_VERSION}"
  tar -xf "$SRC_DIR/zlib-${ZLIB_VERSION}.tar.gz" -C "$SRC_DIR"
  pushd "$SRC_DIR/zlib-${ZLIB_VERSION}" >/dev/null
  ./configure --prefix="$PREFIX" --static
  make -j"$NPROC"
  make install
  popd >/dev/null
fi

# 2. libffi
if [[ ! -f "$PREFIX/lib/libffi.a" ]]; then
  echo "==> Building libffi $LIBFFI_VERSION"
  fetch_tar "https://github.com/libffi/libffi/releases/download/v${LIBFFI_VERSION}/libffi-${LIBFFI_VERSION}.tar.gz" "$SRC_DIR/libffi-${LIBFFI_VERSION}.tar.gz"
  rm -rf "$SRC_DIR/libffi-${LIBFFI_VERSION}"
  tar -xf "$SRC_DIR/libffi-${LIBFFI_VERSION}.tar.gz" -C "$SRC_DIR"
  pushd "$SRC_DIR/libffi-${LIBFFI_VERSION}" >/dev/null
  ./configure \
    --host=aarch64-linux-android \
    --prefix="$PREFIX" \
    --enable-static \
    --disable-shared \
    --disable-docs
  make -j"$NPROC"
  make install
  popd >/dev/null
fi

# 3. pcre2
if [[ ! -f "$PREFIX/lib/libpcre2-8.a" ]]; then
  echo "==> Building pcre2 $PCRE2_VERSION"
  fetch_tar "https://github.com/PCRE2Project/pcre2/releases/download/pcre2-${PCRE2_VERSION}/pcre2-${PCRE2_VERSION}.tar.gz" "$SRC_DIR/pcre2-${PCRE2_VERSION}.tar.gz"
  rm -rf "$SRC_DIR/pcre2-${PCRE2_VERSION}"
  tar -xf "$SRC_DIR/pcre2-${PCRE2_VERSION}.tar.gz" -C "$SRC_DIR"
  pushd "$SRC_DIR/pcre2-${PCRE2_VERSION}" >/dev/null
  ./configure \
    --host=aarch64-linux-android \
    --prefix="$PREFIX" \
    --enable-static \
    --disable-shared \
    --enable-unicode \
    --disable-pcre2grep-libz \
    --disable-pcre2grep-libbz2
  make -j"$NPROC"
  make install
  popd >/dev/null
fi

# 4. glib (static, minimal Android configuration)
if [[ ! -f "$PREFIX/lib/libglib-2.0.a" ]]; then
  echo "==> Building glib $GLIB_VERSION"
  GLIB_MAJOR_MINOR="$(echo "$GLIB_VERSION" | cut -d. -f1-2)"
  fetch_tar "https://download.gnome.org/sources/glib/${GLIB_MAJOR_MINOR}/glib-${GLIB_VERSION}.tar.xz" "$SRC_DIR/glib-${GLIB_VERSION}.tar.xz"
  rm -rf "$SRC_DIR/glib-${GLIB_VERSION}"
  tar -xf "$SRC_DIR/glib-${GLIB_VERSION}.tar.xz" -C "$SRC_DIR"
  BUILD_GLIB="$WORK_DIR/build-glib"
  rm -rf "$BUILD_GLIB"
  meson setup "$BUILD_GLIB" "$SRC_DIR/glib-${GLIB_VERSION}" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dlibdir=lib \
    -Dselinux=disabled \
    -Dxattr=false \
    -Dlibmount=disabled \
    -Dman-pages=disabled \
    -Ddocumentation=false \
    -Dtests=false \
    -Dnls=disabled \
    -Dintrospection=disabled
  ninja -C "$BUILD_GLIB" -j"$NPROC"
  ninja -C "$BUILD_GLIB" install
fi

# 5. pixman
if [[ ! -f "$PREFIX/lib/libpixman-1.a" ]]; then
  echo "==> Building pixman $PIXMAN_VERSION"
  fetch_tar "https://www.cairographics.org/releases/pixman-${PIXMAN_VERSION}.tar.gz" "$SRC_DIR/pixman-${PIXMAN_VERSION}.tar.gz"
  rm -rf "$SRC_DIR/pixman-${PIXMAN_VERSION}"
  tar -xf "$SRC_DIR/pixman-${PIXMAN_VERSION}.tar.gz" -C "$SRC_DIR"
  BUILD_PIXMAN="$WORK_DIR/build-pixman"
  rm -rf "$BUILD_PIXMAN"
  meson setup "$BUILD_PIXMAN" "$SRC_DIR/pixman-${PIXMAN_VERSION}" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dlibdir=lib \
    -Dtests=disabled \
    -Dgtk=disabled \
    -Dlibpng=disabled
  ninja -C "$BUILD_PIXMAN" -j"$NPROC"
  ninja -C "$BUILD_PIXMAN" install
fi

# 6. libslirp (user-mode networking for QEMU -netdev user)
if [[ ! -f "$PREFIX/lib/libslirp.a" ]]; then
  echo "==> Building libslirp $SLIRP_VERSION"
  if [[ ! -d "$SRC_DIR/libslirp" ]]; then
    git clone --depth 1 --branch "$SLIRP_VERSION" https://gitlab.freedesktop.org/slirp/libslirp.git "$SRC_DIR/libslirp"
  fi
  BUILD_SLIRP="$WORK_DIR/build-slirp"
  rm -rf "$BUILD_SLIRP"
  meson setup "$BUILD_SLIRP" "$SRC_DIR/libslirp" \
    --cross-file "$CROSS_FILE" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dlibdir=lib
  ninja -C "$BUILD_SLIRP" -j"$NPROC"
  ninja -C "$BUILD_SLIRP" install
fi

echo "==> Sysroot ready at $PREFIX"
ls -lh "$PREFIX/lib/"*.a
