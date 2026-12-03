#!/usr/bin/env bash
# scripts/build-proot.sh
# Builds PRoot loader, proot, and busybox for arm64-v8a using NDK clang.
#
# STATUS (Phase 0 / 00-03): the binaries currently shipped in
# sandbox/src/main/jniLibs/arm64-v8a/ are UNMODIFIED PREBUILT TERMUX aarch64
# packages (proot 5.1.107.104, libtalloc 2.5.0, libandroid-shmem 0.7,
# busybox 1.38.0-1, libandroid-selinux 14.0.0.11-2, pcre2 10.49). This script
# is the retained source-build recipe for a future hardening pass and is NOT
# the provenance of the Phase 0 artifacts. See 00-03-SPIKE-B-RESULTS.md and
# the Phase 0 verification section of ADR-0003 for the provenance table.
#
# Upstream licenses: PRoot/CARE GPL-2.0-or-later, BusyBox GPL-2.0-only,
# talloc library LGPL-3.0-or-later (the plan's coarse "GPL-3.0" was corrected).
# Source: https://github.com/termux/proot
# Busybox source: https://busybox.net/downloads/busybox-1.36.1.tar.bz2
# Talloc source: https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz
#
# Artifacts produced (copied to sandbox/src/main/jniLibs/arm64-v8a/):
#   - libproot-loader.so (STATIC loader, mapped into guest address space)
#   - libproot.so (proot executable renamed as .so for AGP packaging)
#   - libbusybox.so (busybox for tar/bootstrap applets)
#
# Usage: ./scripts/build-proot.sh
# Requires: NDK 28.2.13676358 at ~/Android/Sdk/ndk/28.2.13676358

set -euo pipefail

NDK_PATH="${HOME}/Android/Sdk/ndk/28.2.13676358"
TOOLCHAIN="${NDK_PATH}/toolchains/llvm/prebuilt/linux-x86_64"
CC="${TOOLCHAIN}/bin/aarch64-linux-android26-clang"
AR="${TOOLCHAIN}/bin/llvm-ar"
RANLIB="${TOOLCHAIN}/bin/llvm-ranlib"
STRIP="${TOOLCHAIN}/bin/llvm-strip"

BUILD_DIR="$(mktemp -d)"
echo "Build directory: ${BUILD_DIR}"

# Cleanup on exit
cleanup() {
    echo "Cleaning up ${BUILD_DIR}"
    rm -rf "${BUILD_DIR}"
}
trap cleanup EXIT

PREFIX="${BUILD_DIR}/install"

# Build talloc
echo "=== Building talloc ==="
TALLOC_SRC="${BUILD_DIR}/talloc"
wget -q "https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz" -O "${BUILD_DIR}/talloc.tar.gz"
tar -xzf "${BUILD_DIR}/talloc.tar.gz" -C "${BUILD_DIR}"
mv "${BUILD_DIR}/talloc-2.5.0" "${TALLOC_SRC}"
cd "${TALLOC_SRC}"

# Create cross-answers for talloc configure
cat > cross-answers.txt << 'EOF'
Checking uname sysname type: "Linux"
Checking uname machine type: "aarch64"
Checking uname release type: "dontcare"
Checking uname version type: "dontcare"
Checking simple C program: OK
building library support: OK
Checking for large file support: OK
Checking for -D_FILE_OFFSET_BITS=64: OK
Checking for WORDS_BIGENDIAN: OK
Checking for C99 vsnprintf: OK
Checking for HAVE_SECURE_MKSTEMP: OK
rpath library support: OK
-Wl,--version-script support: FAIL
Checking correct behavior of strtoll: OK
Checking correct behavior of strptime: OK
Checking for HAVE_IFACE_GETIFADDRS: OK
Checking for HAVE_IFACE_IFCONF: OK
Checking for HAVE_IFACE_IFREQ: OK
Checking getconf LFS_CFLAGS: OK
Checking for large file support without additional flags: OK
EOF

./configure --prefix="${PREFIX}" \
    --disable-rpath \
    --disable-python \
    --cross-compile \
    --cross-answers=cross-answers.txt \
    CC="${CC}" AR="${AR}" RANLIB="${RANLIB}" 2>&1 | tail -20
make -j$(nproc) 2>&1 | tail -20
make install 2>&1 | tail -10

# Build PRoot
echo "=== Building PRoot ==="
PROOT_SRC="${BUILD_DIR}/proot"
git clone --depth 1 --branch proot-5.4.0 https://github.com/termux/proot.git "${PROOT_SRC}" 2>/dev/null || {
    git clone --depth 1 https://github.com/termux/proot.git "${PROOT_SRC}"
}
cd "${PROOT_SRC}"
PROOT_COMMIT=$(git rev-parse HEAD)
echo "PRoot commit: ${PROOT_COMMIT}"

# Build static loader (libproot-loader.so) from src directory with -I.
echo "Building static loader..."
cd "${PROOT_SRC}/src"
${CC} -static -Os -fPIC -shared -I. -o "${BUILD_DIR}/libproot-loader.so" ./loader/loader.c 2>&1 | tail -20
${STRIP} "${BUILD_DIR}/libproot-loader.so"

# Build proot executable (libproot.so) using the GNUmakefile with talloc
echo "Building proot executable..."
cd "${PROOT_SRC}/src"
make -j$(nproc) CC="${CC}" AR="${AR}" RANLIB="${RANLIB}" \
    CFLAGS="-Os -fPIC -I${PREFIX}/include" \
    LDFLAGS="-static -L${PREFIX}/lib -ltalloc" \
    2>&1 | tail -30
if [[ -f "proot" ]]; then
    cp proot "${BUILD_DIR}/libproot.so"
    ${STRIP} "${BUILD_DIR}/libproot.so"
else
    echo "ERROR: proot binary not found after build"
    ls -la
    exit 1
fi

# Build busybox
echo "=== Building Busybox ==="
BUSYBOX_SRC="${BUILD_DIR}/busybox"
wget -q "https://busybox.net/downloads/busybox-1.36.1.tar.bz2" -O "${BUILD_DIR}/busybox.tar.bz2"
tar -xjf "${BUILD_DIR}/busybox.tar.bz2" -C "${BUILD_DIR}"
mv "${BUILD_DIR}/busybox-1.36.1" "${BUSYBOX_SRC}"
cd "${BUSYBOX_SRC}"

# Configure for static build
make defconfig 2>&1 | tail -5
# Enable static build and required applets
sed -i 's/# CONFIG_STATIC is not set/CONFIG_STATIC=y/' .config
sed -i 's/# CONFIG_TAR is not set/CONFIG_TAR=y/' .config
sed -i 's/# CONFIG_GZIP is not set/CONFIG_GZIP=y/' .config
sed -i 's/# CONFIG_BZIP2 is not set/CONFIG_BZIP2=y/' .config
sed -i 's/# CONFIG_XZ is not set/CONFIG_XZ=y/' .config

# Build with NDK clang
make -j$(nproc) CC="${CC}" AR="${AR}" RANLIB="${RANLIB}" CFLAGS="-Os -fPIC" LDFLAGS="-static" 2>&1 | tail -20
cp busybox "${BUILD_DIR}/libbusybox.so"
${STRIP} "${BUILD_DIR}/libbusybox.so"

# Verify artifacts
echo "=== Verifying artifacts ==="
for f in libproot-loader.so libproot.so libbusybox.so; do
    if [[ -f "${BUILD_DIR}/${f}" ]]; then
        file "${BUILD_DIR}/${f}"
        ls -lh "${BUILD_DIR}/${f}"
    else
        echo "ERROR: ${f} not found!"
        exit 1
    fi
done

# Copy to sandbox module
TARGET_DIR="/home/psychofsih/AndroidStudioProjects/CogSack/sandbox/src/main/jniLibs/arm64-v8a"
mkdir -p "${TARGET_DIR}"
cp "${BUILD_DIR}/libproot-loader.so" "${TARGET_DIR}/"
cp "${BUILD_DIR}/libproot.so" "${TARGET_DIR}/"
cp "${BUILD_DIR}/libbusybox.so" "${TARGET_DIR}/"

echo "=== Artifacts copied to ${TARGET_DIR} ==="
ls -lh "${TARGET_DIR}/"

echo "=== Build complete ==="
echo "PRoot commit: ${PROOT_COMMIT}"
echo "Busybox version: 1.36.1"
echo "Talloc version: 2.5.0"