# RebirthRoot

A compact Android front-end and learning project for an **in-memory root chain**. It runs the exploit through Shizuku and can hand root management to a KernelSU-compatible SU manager.

Repository: **https://github.com/xplicit-dev/RebirthRoot**

Current release: **v2.1 (versionCode 7)**

![RebirthRoot Home](docs/rebirth-home.png)

## Tested configuration

- **Device:** Nothing Phone 2 (codename **Pong**)
- **Android / firmware:** Android 16, Nothing OS 4.1, build `B4.1-261014-1615`
- **Kernel:** `5.10.252-android12-9-00029-g6315c5776365-ab15925896`
- **Matching source commit:** `6315c5776365b6948ed1a2531b0e268c00c16be3`
- **ABI:** `arm64-v8a`
- **Bootloader:** locked. No kernel or partition was flashed; root exists only in memory.

This is the only configuration tested. Symbol addresses and structure offsets in the exploit are specific to this kernel build; do not expect the binaries to work on another device or kernel.

## CVE and what is new

RebirthRoot uses **CVE-2026-143204**, a Use-After-Rebirth TCP use-after-free in the Linux kernel. It is an **existing CVE**, not a new vulnerability discovered by this project.

- Reported by **Hyunwoo Kim (@v4bel)**; the technical report and Ubuntu PoC are at [V4bel/UAR](https://github.com/V4bel/UAR).
- [oss-security report](https://www.openwall.com/lists/oss-security/2026/12/09/12)
- [CVE-2026-143204 record](https://www.cve.org/CVERecord?id=CVE-2026-143204)
- The sibling bug **CVE-2026-143466** is not used here.

What is different in this project is the **Android 16 / arm64 / Linux 5.10 port** and the post-exploitation chain needed for this kernel: the UAR trigger, a pipe/io_uring credential leak, a CFI-safe destructor write chain, and an SELinux/ptrace finish. That is new engineering on top of an existing, assigned CVE; it was not submitted as a new CVE.

## How the exploit works

The trigger is the CVE-2026-143204 TCP request-child out-of-order-queue shallow-copy use-after-free. The full walkthrough is intentionally concise; the source is in [`exploit/`](exploit/).

1. **UAR trigger.** TCP socket role transitions leave a stale request-child state. A dual-lane race and a deliberately slow classic-BPF socket filter widen the window; the Pong configuration uses a 616-instruction filter because of the device's `net.core.optmem_max` limit.
2. **Stage A — KASLR and credential leak.** The UAF frees an order-3 `sk_buff` page. Reclaiming it with pipe buffers leaks a kernel text pointer (`anon_pipe_buf_ops`) and the KASLR slide. Reclaiming it with an `io_ring_ctx` leaks the current process's `sq_creds` pointer (offset `0x398`).
3. **Stage B — capability and SELinux write.** A second race frees an `skbuff_fclone_cache` page. Controlled AF_UNIX messages reclaim that page with fake skb/fclone/sock/proto structures. A fake rb-tree causes the CFI-valid destructors `sock_rfree` and `__sock_wfree` to subtract from `cap_effective` (setting capability bits 8–63) and clear `selinux_state.enforcing`.
4. **Root shell.** With `CAP_SYS_PTRACE` and permissive SELinux, the engine ptrace-injects `root_payload` into `ueventd`. `root_payload` listens on `127.0.0.1:14444` and provides uid 0.
5. **App path.** Shizuku's UserService (uid 2000, seccomp 0) runs `pwn_stage`. If an SU manager is selected, the app late-loads its kernel module and uses its su-compatible path to restore permissive SELinux. Reboot clears the in-memory root and the late-loaded module.

The trigger core is adapted from the public UAR code in `exploit/uar_ubuntu_race.c`; its original copyright header is retained. The Android port and the Stage A/Stage B chain are in `exploit/pwn_stage.c`.

## Running on the device

Requirements: Android 16 with the tested kernel, [Shizuku](https://github.com/RikkaApps/Shizuku/releases) running with its ADB backend, and optionally an installed SU manager APK.

Start Shizuku after a reboot:

```sh
APKDIR=$(adb shell 'dirname "$(pm path moe.shizuku.privileged.api | sed "s/package://")"' | tr -d '\r')
adb shell "$APKDIR/lib/arm64/libshizuku.so"
```

Then:

1. Install `RebirthRoot.apk`: `adb install -r RebirthRoot.apk`.
2. Open **RebirthRoot**. The first card shows **Root status** (Rooted / Not rooted).
3. Under **Shizuku**, tap **Allow** (or **Open** until the service is running; the app asks for Shizuku permission when needed).
4. Choose an **SU manager**:
   - **Auto-detect** finds BakaSU / ReSukiSU, KernelSU, or KernelSU Next.
   - **Choose app…** opens a searchable installed-app picker with app icons, names, and package names. The selected app can be changed from the SU-manager card.
   - If nothing is selected or detected, the exploit can still finish without an SU-manager handoff.
5. Tap **Exploit**. The terminal shows the launch command/script and live engine output.
6. On success the terminal shows a green **Success** result with **Copy Logs** and **Done**. Done returns Home; Copy Logs copies the full script and output. On failure the result is red with **Copy Logs**.

![SU-manager app picker](docs/rebirth-app-picker.png)

The success screen:

![Success screen](docs/rebirth-success.png)

After a successful SU handoff, `adb shell su -c id` returns `uid=0(root)` with the `u:r:ksu:s0` context. A reboot removes the root shell, the late-loaded manager module and the permissive SELinux state.

## SU-manager handoff

When the engine reports `PWN_SUCCESS` and a manager package is selected, RebirthRoot:

1. installs `rebirth_su` and enables `su_compat` in the manager's `.feature_config`;
2. calls the selected package's `libksud.so late-load` for the current kernel KMI (and passes `--allow-shell` when its CLI supports it);
3. calls `/system/bin/su` from the Shizuku shell to verify uid 0 and run `setenforce 0`.

The manager selector and app picker are part of the Home screen. An **About** card on Home includes the CVE summary, the project repository link, credits, and the warranty/learning notice.

## Build from source

### App

```sh
cd RebirthRoot
./build.sh
adb install -r RebirthRoot.apk
```

### Exploit binaries

The source is in `exploit/`. With Android NDK r28.2 installed:

```sh
cd RebirthRoot
ANDROID_NDK_HOME=/path/to/android-ndk/28.2.13676358 ./exploit/build.sh
cp exploit/pwn_stage exploit/root_payload app/src/main/assets/
./build.sh
```

The `rebirth_su` helper source is `native/rebirth_su.c`. Prebuilt copies of the engine assets are included under `app/src/main/assets/`.

## Repository layout

- `app/src/main/java/com/rebirthroot/` — Home UI, Shizuku engine manager, AIDL service, SU-manager support and the app picker.
- `exploit/` — UAR/Android exploit sources and exploit build script.
- `native/rebirth_su.c` — SU feature-config helper.
- `docs/` — screenshots.
- `RebirthRoot.apk` — release build for the tested device.

## Credits and references

Required for the exploit work:

- **[V4bel/UAR](https://github.com/V4bel/UAR)** — Hyunwoo Kim (@v4bel): CVE-2026-143204 discovery/report, public technical writeup and Ubuntu PoC. The trigger code is adapted from this work, with the original header retained.
- **[NothingOSS/android_kernel_msm-5.10_nothing_sm8475](https://github.com/NothingOSS/android_kernel_msm-5.10_nothing_sm8475/commit/6315c5776365b6948ed1a2531b0e268c00c16be3)** — exact kernel source used for symbol, structure and code-path analysis.
- **[spike0en/nothing_archive](https://github.com/spike0en/nothing_archive)** — boot-image archive used to obtain the tested firmware image for analysis.

Runtime and SU integration:

- **[RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku)** — uid-2000 UserService runtime.
- **[Baka-SU/BakaSU](https://github.com/Baka-SU/BakaSU)** — BakaSU / ReSukiSU late-load, feature-config and app-profile source.
- **[tiann/KernelSU](https://github.com/tiann/KernelSU)** — KernelSU lineage supported by the handoff.

Other CVEs and repositories reviewed during early research were not part of the working chain and are not required to reproduce this root.

## Learning, warranty and safe use

This project is for **learning and security research on devices you own or are explicitly authorized to test**. Rooting may **void your warranty**, erase data, break OTA updates or Play Integrity, and can crash or destabilize the device. No warranty is provided; use at your own risk. Do not use it on a device you do not own.
