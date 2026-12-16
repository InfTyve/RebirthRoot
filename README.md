# RebirthRoot

![RebirthRoot app icon](docs/icon.png)

In-memory Android root front end built with Shizuku and optional KernelSU-compatible SU-manager handoff.

Repo: https://github.com/xplicit-dev/RebirthRoot  
Release: v1.0

## Tested on

- Device: Nothing Phone 2 (Pong)
- Android 16 / Nothing OS 4.1, build B4.1-261014-1615
- Kernel: `5.10.252-android12-9-00029-g6315c5776365-ab15925896`
- ABI: arm64-v8a; bootloader locked; no flashing

## CVE

CVE-2026-143204 — Use-After-Rebirth TCP use-after-free, reported by Hyunwoo Kim (@v4bel).

- https://github.com/V4bel/UAR
- https://www.openwall.com/lists/oss-security/2026/12/09/12
- https://www.cve.org/CVERecord?id=CVE-2026-143204

## Exploit summary

- **Trigger:** TCP request-child out-of-order-queue UAF via CVE-2026-143204.
- **Leak:** pipe and io_uring reclamation → KASLR slide and credential pointer.
- **Write:** fake rb-tree → `sock_rfree` / `__sock_wfree` → capability bits and SELinux off.
- **Finish:** ptrace `ueventd` → root payload; optional SU-manager late-load.

## Install

1. Install `RebirthRoot.apk`.
2. Allow access to Shizuku.
3. Select an SU manager.
4. Tap **Exploit**.

Shizuku must be running. A reboot clears root.

## Build

```sh
./build.sh
```

## Credits

- [V4bel/UAR](https://github.com/V4bel/UAR) — Hyunwoo Kim (@v4bel), CVE-2026-143204 research and public PoC.
- [NothingOSS kernel source](https://github.com/NothingOSS/android_kernel_msm-5.10_nothing_sm8475/commit/6315c5776365b6948ed1a2531b0e268c00c16be3) — kernel/symbol reference.
- [spike0en/nothing_archive](https://github.com/spike0en/nothing_archive) — boot-image reference.
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — runtime.
- [Baka-SU/BakaSU](https://github.com/Baka-SU/BakaSU) — SU-manager handoff.

## Disclaimer

For learning and research on devices you own. Rooting may void warranty and erase data. Use at your own risk.
