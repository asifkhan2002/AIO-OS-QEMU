#!/usr/bin/env python3
"""
Downloads official GPLv2/LGPL/BSD Android aarch64 QEMU 11.x packages from Termux's
repository, resolves the exact transitive DT_NEEDED ELF closure, rewrites versioned
DT_NEEDED/DT_SONAME strings strictly in-place so every library ends in .so (required
by Android Gradle jniLibs packaging), rewrites DT_RUNPATH to $ORIGIN, verifies no
unresolved non-system NEEDED symbols remain, and extracts essential pc-bios firmware
ROMs into app/src/main/assets/firmware/.

Also writes THIRD_PARTY_PACKAGES.txt and SHA256SUMS.txt for GPLv2 compliance.
"""
import io
import os
import re
import hashlib
import shutil
import struct
import tarfile
import urllib.request

BASE = "https://packages.termux.dev/apt/termux-main/"
ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
WORK = "/tmp/tmx_bundle"
OUT_LIBS = os.path.join(ROOT, "app", "src", "main", "jniLibs", "arm64-v8a")
OUT_FW = os.path.join(ROOT, "app", "src", "main", "assets", "firmware")

# Standard Android NDK/Bionic system libraries already provided by Android OS
SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so",
    "libOpenSLES.so", "libaaudio.so", "libEGL.so", "libGLESv2.so",
    "libGLESv3.so", "libvulkan.so", "libmediandk.so", "libstdc++.so",
    "libcamera2ndk.so", "libneuralnetworks.so",
}

TARGET_BINS = {
    "qemu-system-x86-64-headless": ("qemu-system-x86_64", "libqemu-system-x86_64.so"),
    "qemu-system-i386-headless": ("qemu-system-i386", "libqemu-system-i386.so"),
    "qemu-system-aarch64-headless": ("qemu-system-aarch64", "libqemu-system-aarch64.so"),
    "qemu-utils": ("qemu-img", "libqemu-img.so"),
}

os.makedirs(WORK, exist_ok=True)
os.makedirs(OUT_LIBS, exist_ok=True)
os.makedirs(OUT_FW, exist_ok=True)

pkg_index_path = "/tmp/tmx/Packages"
if not os.path.exists(pkg_index_path):
    os.makedirs("/tmp/tmx", exist_ok=True)
    print("Downloading Termux aarch64 Packages index...")
    urllib.request.urlretrieve(BASE + "dists/stable/main/binary-aarch64/Packages", pkg_index_path)

raw = open(pkg_index_path, errors="replace").read()
pkgs = {}
provides = {}
for block in raw.split("\n\n"):
    d = {}
    for line in block.splitlines():
        if ":" in line and not line.startswith(" "):
            k, v = line.split(":", 1)
            d[k.strip()] = v.strip()
    if "Package" in d:
        pkgs[d["Package"]] = d
        for pv in d.get("Provides", "").split(","):
            pv = pv.strip().split("(")[0].strip()
            if pv:
                provides[pv] = d["Package"]


def download_deb(name):
    if name not in pkgs:
        name = provides.get(name, name)
    p = pkgs[name]
    out = os.path.join(WORK, f"{name}.deb")
    if not os.path.exists(out):
        # Reuse already downloaded qemu debs from /tmp/tmx if present
        alt = os.path.join("/tmp/tmx", f"{name}.deb")
        if os.path.exists(alt):
            shutil.copyfile(alt, out)
        else:
            print(f"  GET {name} ({p['Version']}, {int(p.get('Size', 0))/1024:.0f} KB)")
            urllib.request.urlretrieve(BASE + p["Filename"], out)
    return out, p


def extract_deb(deb_path, dst):
    if os.path.exists(dst):
        return
    os.makedirs(dst, exist_ok=True)
    data = open(deb_path, "rb").read()
    pos = 8
    while pos < len(data):
        hdr = data[pos:pos+60]
        pos += 60
        fname = hdr[:16].decode().strip().rstrip("/")
        fsize = int(hdr[48:58].decode().strip())
        content = data[pos:pos+fsize]
        pos += fsize + (fsize % 2)
        if fname.startswith("data.tar"):
            with tarfile.open(fileobj=io.BytesIO(content), mode="r:*") as tf:
                for member in tf.getmembers():
                    # Safe extract skipping special devices
                    if member.isdev() or member.isfifo():
                        continue
                    try:
                        tf.extract(member, dst)
                    except Exception:
                        pass


def parse_elf_needed_and_align(path):
    b = open(path, "rb").read()
    if b[:4] != b"\x7fELF" or b[4] != 2 or b[5] != 1:
        return [], [], []
    e_phoff = struct.unpack_from("<Q", b, 32)[0]
    e_phentsize = struct.unpack_from("<H", b, 54)[0]
    e_phnum = struct.unpack_from("<H", b, 56)[0]
    e_shoff = struct.unpack_from("<Q", b, 40)[0]
    e_shentsize = struct.unpack_from("<H", b, 58)[0]
    e_shnum = struct.unpack_from("<H", b, 60)[0]
    aligns = []
    for i in range(e_phnum):
        o = e_phoff + i * e_phentsize
        pt, _, _, _, _, _, _, pa = struct.unpack_from("<IIQQQQQQ", b, o)
        if pt == 1:
            aligns.append(pa)
    secs = [struct.unpack_from("<IIQQQQIIQQ", b, e_shoff + i * e_shentsize) for i in range(e_shnum)]
    needed = []
    soname = []
    for sh in secs:
        if sh[1] == 6:
            dyn_off, dyn_sz, str_idx = sh[4], sh[5], sh[6]
            str_off = secs[str_idx][4]
            for j in range(0, dyn_sz, 16):
                tag, val = struct.unpack_from("<qQ", b, dyn_off + j)
                if tag == 0:
                    break
                if tag in (1, 14):
                    end = b.index(b"\0", str_off + val)
                    s = b[str_off + val:end].decode()
                    if tag == 1:
                        needed.append(s)
                    else:
                        soname.append(s)
    return needed, soname, aligns


def map_so_name(name):
    if name in SYSTEM_LIBS:
        return name
    # Avoid colliding with Android /system/lib64/libz.so
    if name in ("libz.so", "libz.so.1"):
        return "libz1.so"
    if name.endswith(".so"):
        return name
    # Replace .so.<version> -> .so (preserving uniqueness if short enough)
    m = re.match(r"^(.+)\.so\.([0-9]+(?:\.[0-9]+)*)$", name)
    if m:
        base, ver = m.group(1), m.group(2)
        if base == "libcrypto" and ver == "3":
            return "libcryp3.so"
        if base == "libssl" and ver == "3":
            return "libssl3.so"
        return f"{base}.so"
    return name


def patch_elf_strings(path, rename_map):
    data = bytearray(open(path, "rb").read())
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        return
    e_shoff = struct.unpack_from("<Q", data, 40)[0]
    e_shentsize = struct.unpack_from("<H", data, 58)[0]
    e_shnum = struct.unpack_from("<H", data, 60)[0]
    secs = [struct.unpack_from("<IIQQQQIIQQ", data, e_shoff + i * e_shentsize) for i in range(e_shnum)]
    for sh in secs:
        if sh[1] == 6:  # SHT_DYNAMIC
            dyn_off, dyn_sz, str_idx = sh[4], sh[5], sh[6]
            str_off = secs[str_idx][4]
            for j in range(0, dyn_sz, 16):
                tag, val = struct.unpack_from("<qQ", data, dyn_off + j)
                if tag == 0:
                    break
                if tag in (1, 14):  # DT_NEEDED, DT_SONAME
                    s_start = str_off + val
                    s_end = data.index(b"\0", s_start)
                    old = data[s_start:s_end].decode()
                    new = rename_map.get(old, old)
                    if new != old:
                        new_b = new.encode()
                        old_len = s_end - s_start
                        assert len(new_b) <= old_len, f"Cannot patch {old} -> {new} (longer)"
                        data[s_start:s_start + len(new_b)] = new_b
                        for k in range(s_start + len(new_b), s_end):
                            data[k] = 0
                elif tag in (15, 29):  # DT_RPATH / DT_RUNPATH -> $ORIGIN
                    s_start = str_off + val
                    s_end = data.index(b"\0", s_start)
                    old_len = s_end - s_start
                    orig = b"$ORIGIN"
                    if len(orig) <= old_len:
                        data[s_start:s_start + len(orig)] = orig
                        for k in range(s_start + len(orig), s_end):
                            data[k] = 0
    open(path, "wb").write(data)


# Step 1: Collect full transitive package set to locate every real lib*.so*
def resolve_pkg_closure(roots):
    seen = set()
    stack = list(roots)
    while stack:
        n = stack.pop()
        if n in seen:
            continue
        p = pkgs.get(n) or pkgs.get(provides.get(n, ""))
        if not p:
            continue
        real = p["Package"]
        if real in seen:
            continue
        seen.add(real)
        for dep in p.get("Depends", "").split(","):
            dep = dep.strip().split("|")[0].strip().split("(")[0].strip()
            if dep and dep not in seen:
                stack.append(dep)
    return sorted(seen)


# Skip obviously huge non-linked packages like python
all_pkgs = resolve_pkg_closure(list(TARGET_BINS.keys()))
all_pkgs = [p for p in all_pkgs if p not in ("python", "xorgproto", "xorg-util-macros", "qemu-common", "ca-certificates", "resolv-conf", "libx11", "libxcb", "libxext", "libxi", "libxv", "libxau", "libxdmcp", "graphene", "abseil-cpp", "libwebrtc-audio-processing", "libsqlite", "libsoxr", "libtheora")]

print(f"Downloading & extracting {len(all_pkgs)} candidate Termux packages...")
lib_index = {}  # soname/filename -> real extracted file path
used_pkg_meta = {}

for pkg_name in all_pkgs:
    deb, meta = download_deb(pkg_name)
    dst = os.path.join(WORK, "ext", pkg_name)
    extract_deb(deb, dst)
    used_pkg_meta[pkg_name] = meta
    lib_dir = os.path.join(dst, "data", "data", "com.termux", "files", "usr", "lib")
    if os.path.isdir(lib_dir):
        for fn in os.listdir(lib_dir):
            full = os.path.join(lib_dir, fn)
            if ".so" in fn and os.path.isfile(full):
                # Follow symlinks within package extraction dir
                real = full
                if os.path.islink(full):
                    target = os.readlink(full)
                    cand = target if os.path.isabs(target) else os.path.join(lib_dir, target)
                    if os.path.isfile(cand):
                        real = cand
                lib_index.setdefault(fn, (real, pkg_name))
    # Also check pulseaudio subdir (libpulsecommon-*.so lives in usr/lib/pulseaudio/)
    pa_dir = os.path.join(lib_dir, "pulseaudio")
    if os.path.isdir(pa_dir):
        for fn in os.listdir(pa_dir):
            full = os.path.join(pa_dir, fn)
            if ".so" in fn and os.path.isfile(full):
                lib_index.setdefault(fn, (full, pkg_name))

# Step 2: BFS from the 4 QEMU binaries to find ONLY actually-needed shared libraries
needed_files = {}  # original soname -> (real_path, pkg_name)
queue = []
bundled_bins = {}

for pkg_name, (src_name, dst_name) in TARGET_BINS.items():
    p = os.path.join(WORK, "ext", pkg_name, "data", "data", "com.termux", "files", "usr", "bin", src_name)
    assert os.path.isfile(p), f"Missing binary {p}"
    bundled_bins[dst_name] = p
    needed, _, aligns = parse_elf_needed_and_align(p)
    print(f"BIN {dst_name}: align={[hex(a) for a in aligns]}, direct deps={len(needed)}")
    for n in needed:
        if n not in SYSTEM_LIBS:
            queue.append(n)

visited_needed = set()
missing = set()
while queue:
    soname = queue.pop(0)
    if soname in visited_needed or soname in SYSTEM_LIBS:
        continue
    visited_needed.add(soname)
    entry = lib_index.get(soname)
    if not entry:
        # Try unversioned or fallback match
        alt = map_so_name(soname)
        entry = lib_index.get(alt)
    if not entry:
        missing.add(soname)
        continue
    real_path, pkg_name = entry
    needed_files[soname] = (real_path, pkg_name)
    sub_needed, _, _ = parse_elf_needed_and_align(real_path)
    for sn in sub_needed:
        if sn not in visited_needed and sn not in SYSTEM_LIBS:
            queue.append(sn)

print(f"\nResolved {len(needed_files)} transitive shared libraries.")
if missing:
    print("MISSING NEEDED LIBS:", sorted(missing))

# Check if any mapped filenames collide!
rename_map = {}
mapped_reverse = {}
for soname, (real_path, _) in sorted(needed_files.items()):
    mapped = map_so_name(soname)
    prev = mapped_reverse.get(mapped)
    if prev and prev != os.path.realpath(real_path):
        print(f"WARNING COLLISION: {soname} -> {mapped} collides with existing file!")
        # Disambiguate cleanly preserving <= len(soname)
        base = mapped[:-3]
        candidate = f"{base[:max(1, len(soname)-4)]}2.so"
        mapped = candidate
    mapped_reverse[mapped] = os.path.realpath(real_path)
    rename_map[soname] = mapped

# Clean output jniLibs dir
for fn in os.listdir(OUT_LIBS):
    os.remove(os.path.join(OUT_LIBS, fn))

# Copy & patch executables
total_bytes = 0
for dst_name, src_path in bundled_bins.items():
    out_p = os.path.join(OUT_LIBS, dst_name)
    shutil.copyfile(src_path, out_p)
    patch_elf_strings(out_p, rename_map)
    os.chmod(out_p, 0o755)
    total_bytes += os.path.getsize(out_p)

# Copy & patch libraries (dedup by mapped name)
copied_mapped = set()
included_pkgs = set(TARGET_BINS.keys())
for soname, (real_path, pkg_name) in sorted(needed_files.items()):
    mapped = rename_map[soname]
    included_pkgs.add(pkg_name)
    if mapped in copied_mapped:
        continue
    copied_mapped.add(mapped)
    out_p = os.path.join(OUT_LIBS, mapped)
    shutil.copyfile(real_path, out_p)
    patch_elf_strings(out_p, rename_map)
    os.chmod(out_p, 0o755)
    total_bytes += os.path.getsize(out_p)

# Step 3: Verify ZERO broken DT_NEEDED references inside OUT_LIBS
present = set(os.listdir(OUT_LIBS))
broken = []
non_16k = []
for fn in sorted(present):
    if not fn.endswith(".so"):
        continue
    p = os.path.join(OUT_LIBS, fn)
    needed, _, aligns = parse_elf_needed_and_align(p)
    if aligns and min(aligns) < 0x4000:
        non_16k.append((fn, [hex(a) for a in aligns]))
    for n in needed:
        if n not in SYSTEM_LIBS and n not in present:
            broken.append((fn, n))

print(f"\nBundled {len(present)} files into jniLibs/arm64-v8a/ ({total_bytes / (1024*1024):.1f} MB uncompressed)")
print(f"Broken DT_NEEDED refs: {len(broken)}")
for b in broken[:20]:
    print("  BROKEN:", b)
print(f"Non-16KB aligned libs: {len(non_16k)}")
for a in non_16k[:10]:
    print("  ALIGN:", a)

# Step 4: Download & extract essential firmware ROMs from qemu-common
qc_deb, qc_meta = download_deb("qemu-common")
included_pkgs.add("qemu-common")
used_pkg_meta["qemu-common"] = qc_meta
qc_ext = os.path.join(WORK, "ext", "qemu-common")
extract_deb(qc_deb, qc_ext)
fw_src = os.path.join(qc_ext, "data", "data", "com.termux", "files", "usr", "share", "qemu")
ESSENTIAL_FW = [
    "bios-256k.bin", "bios.bin", "bios-microvm.bin",
    "vgabios.bin", "vgabios-stdvga.bin", "vgabios-cirrus.bin", "vgabios-qxl.bin",
    "vgabios-ramfb.bin", "vgabios-virtio.bin", "vgabios-bochs-display.bin",
    "efi-e1000.rom", "efi-e1000e.rom", "efi-rtl8139.rom", "efi-ne2k_pci.rom", "efi-virtio.rom",
    "pxe-e1000.rom", "pxe-rtl8139.rom", "pxe-ne2k_pci.rom", "pxe-virtio.rom",
    "kvmvapic.bin", "linuxboot_dma.bin", "multiboot_dma.bin", "qboot.rom",
    "edk2-x86_64-code.fd", "edk2-i386-vars.fd", "edk2-aarch64-code.fd", "edk2-arm-vars.fd",
]
for fn in os.listdir(OUT_FW):
    fp = os.path.join(OUT_FW, fn)
    if os.path.isdir(fp):
        shutil.rmtree(fp)
    else:
        os.remove(fp)
fw_bytes = 0
for fw in ESSENTIAL_FW:
    src = os.path.join(fw_src, fw)
    if os.path.isfile(src):
        shutil.copyfile(src, os.path.join(OUT_FW, fw))
        fw_bytes += os.path.getsize(src)
print(f"Copied essential firmware ROMs to assets/firmware/ ({fw_bytes / (1024*1024):.1f} MB)")

# Copy keymaps dir for VNC keyboard mapping
km_src = os.path.join(fw_src, "keymaps")
km_dst = os.path.join(OUT_FW, "keymaps")
if os.path.isdir(km_src):
    shutil.copytree(km_src, km_dst, dirs_exist_ok=True)
    print("Copied QEMU keymaps.")

# Step 5: Write GPLv2 compliance provenance & SHA256SUMS
with open(os.path.join(OUT_LIBS, "THIRD_PARTY_PACKAGES.txt"), "w") as f:
    f.write("AIO OS Bundled Android arm64-v8a QEMU & Runtime Libraries\n")
    f.write("Source repository: https://packages.termux.dev/apt/termux-main/\n")
    f.write("Build recipes & patches: https://github.com/termux/termux-packages\n")
    f.write("QEMU License: GPL-2.0-only (https://gitlab.com/qemu-project/qemu)\n\n")
    for p in sorted(included_pkgs):
        m = used_pkg_meta.get(p, pkgs.get(p, {}))
        f.write(f"{p} {m.get('Version', '')}  {m.get('Filename', '')}\n")

with open(os.path.join(OUT_LIBS, "SHA256SUMS.txt"), "w") as f:
    for fn in sorted(os.listdir(OUT_LIBS)):
        if fn.endswith(".so"):
            h = hashlib.sha256(open(os.path.join(OUT_LIBS, fn), "rb").read()).hexdigest()
            f.write(f"{h}  {fn}\n")

print("DONE!")
