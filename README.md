# <img src="docs/icon.png" width="28" height="28" alt="RebirthRoot app icon"> RebirthRoot

In-memory Android root front end built with Shizuku and optional KernelSU-compatible SU-manager handoff.  
Release: **v1.1** (versionCode 9)

## Interface

<table>
  <tr>
    <td align="center"><a href="docs/screenshots/home-readiness.webp"><img src="docs/screenshots/home-readiness.webp" width="230" alt="RebirthRoot Home showing Shizuku access, device readiness and exploit steps"></a><br><sub><b>Home</b> — guided steps</sub></td>
    <td align="center"><a href="docs/screenshots/exploit-success.jpg"><img src="docs/screenshots/exploit-success.jpg" width="230" alt="RebirthRoot exploit log ending in PWN_SUCCESS"></a><br><sub><b>Exploit</b> — successful run</sub></td>
    <td align="center"><a href="docs/screenshots/rooted-handoff.jpg"><img src="docs/screenshots/rooted-handoff.jpg" width="230" alt="RebirthRoot Home after root, with the Assign root to a manager step"></a><br><sub><b>Rooted</b> — handoff ready</sub></td>
  </tr>
  <tr>
    <td align="center"><a href="docs/screenshots/kernelsu-next.webp"><img src="docs/screenshots/kernelsu-next.webp" width="230" alt="KernelSU Next manager showing Working LKM mode after handoff"></a><br><sub><b>KernelSU Next</b> — manager active</sub></td>
    <td align="center"><a href="docs/screenshots/root-assigned.jpg"><img src="docs/screenshots/root-assigned.jpg" width="230" alt="RebirthRoot Home showing KernelSU Next is managing the active root session"></a><br><sub><b>Rooted</b> — manager assigned</sub></td>
    <td align="center"><a href="docs/screenshots/root-terminal.jpg"><img src="docs/screenshots/root-terminal.jpg" width="230" alt="RebirthRoot Root terminal with an inline uid-0 shell prompt"></a><br><sub><b>Root terminal</b> — inline prompt</sub></td>
  </tr>
</table>

## What's new in v1.1

- **Guided Steps flow** — Shizuku access, Device readiness, Run the exploit, Assign root to a manager. Completed steps get a green check, the active step is highlighted, and finished sections are hidden when root is live.
- **Live root status** — the top card reports Rooted / Not rooted and offers **Unroot & Reboot**.
- **Device readiness** — boot-settle (120 s) and CPU-load gates with a **Reduce CPU load** action. The Exploit button enables only when ready; **Exploit anyway** opens a caution dialog for soft-wait states.
- **Rooted state awareness** — when already rooted, the readiness and exploit steps disappear and the flow goes straight to the SU-manager handoff.
- **SU-manager handoff** — select KernelSU Next, KernelSU, BakaSU, ReSukiSU or another installed manager inside the Assign root step. The manager's `libksud.so late-load` and `su_compat` handoff run from there.
- **Inline Root terminal** — shown as a bottom tab when rooted. Tap the terminal, type at the `$` prompt and press the keyboard's Send arrow. Quick commands stay in the strip above; each command currently runs in a fresh root shell.
- **Device info in the log** — the device model, Android/API, kernel, ABI, SELinux state, selected manager and app version are prepended to the exploit log.
- **Reliability updates** — up to 8 race passes, failed-boot state persists until reboot, and an active/leftover `pwn_stage` blocks another attempt.
- **minSdk 29** — installs on Android 10+; the exploit itself is still kernel-specific and only validated on the tested kernel below.

## Tested on

- Device: Nothing Phone 2 (Pong)
- Android 16 / Nothing OS 4.1, build B4.1-261014-1615
- Kernel: `5.10.252-android12-9-00029-g6315c5776365-ab15925896`
- ABI: arm64-v8a; bootloader locked; no flashing

## CVE: CVE-2026-143204 (Use-After-Rebirth TCP UAF)

CVE-2026-143204 is one of the **Use-After-Rebirth (UAR)** bugs in the Linux TCP/IP stack, reported by Hyunwoo Kim (@v4bel) and published on oss-security in December 2026. UAR covers cases where a socket is reused after its role or address family changes while old state remains reachable.

For CVE-2026-143204, the `listen() + shutdown() + connect()` and `connect() + connect(AF_UNSPEC) + listen()` role transitions can leave stale request-child state. The public Ubuntu PoC exploits one consequence of this: a **use-after-free in the out-of-order queue**. Upstream commit `8cc3aef0cb19` records the socket state when it is unhashed and blocks these transitions.

The separate `CVE-2026-143466` (`IPV6_ADDRFORM`) variant is not used by RebirthRoot.

- Public research and PoC: https://github.com/V4bel/UAR
- Report: https://www.openwall.com/lists/oss-security/2026/12/09/12
- CVE record: https://www.cve.org/CVERecord?id=CVE-2026-143204

### Android CVE template

The Android exploit files are also available as a standalone porting template with **zeroed kernel parameters**:

**[xplicit-dev/CVE-2026-143204-UAR-Android](https://github.com/xplicit-dev/CVE-2026-143204-UAR-Android)**

It contains the exploit chain, a single `kernel_params.h` of zeroed symbol addresses / structure offsets, a porting checklist and technical notes. Use it as the starting point for another kernel build; RebirthRoot's source contains the tested values.

## Exploit summary

The chain is implemented in:

- `exploit/uar_ubuntu_race.c` — CVE-2026-143204 UAR trigger adapted from the public Ubuntu PoC; the original copyright header is retained.
- `exploit/pwn_stage.c` — Android / arm64 / Linux 5.10 port and the Stage A/B escalation chain.
- `exploit/root_payload.c` — uid-0 root shell listener installed by the final stage.
- `native/rebirth_su.c` and `SuManagerSupport.java` — optional SU-manager feature config and handoff.
- `RebirthUserService.java` and `EngineManager.java` — runs the engine through the Shizuku UserService.

1. **UAR trigger.** `exploit/pwn_stage.c` includes the race in `exploit/uar_ubuntu_race.c`. TCP socket role transitions leave a stale request child in the out-of-order queue. A dual-lane race and a classic-BPF socket filter widen the window. On the test device, `net.core.optmem_max` limits the filter to roughly 616 instructions, so the port uses that smaller filter and repeats attempts until the gate conditions (`victim_ooo=1`, `victim_rmem=0`, `victim_backlog=0`) are reached.
2. **Stage A — KASLR and credential leak.** The UAF frees an order-3 `sk_buff` page. Reclaiming it with pipe buffers leaks `anon_pipe_buf_ops` and the KASLR slide. Reclaiming the page with an `io_ring_ctx` then leaks the current process's `sq_creds` pointer at offset `0x398`. The io_uring path is used because the app sandbox blocks io_uring; the Shizuku service runs as uid 2000 with seccomp disabled.
3. **Stage B — capability and SELinux write.** A second race frees an `skbuff_fclone_cache` page. Controlled AF_UNIX messages reclaim it with fake skb, fclone, sock and proto structures. A fake rb-tree calls the CFI-valid destructors `sock_rfree` and `__sock_wfree` to subtract from `cap_effective` (yielding `0xffffffffffffff00`) and clear `selinux_state.enforcing`. The public Ubuntu final stage does not work here because SysV `msg_msg` is unavailable and the `commit_creds` destructor is blocked by CFI.
4. **Root shell.** With `CAP_SYS_PTRACE` and permissive SELinux, the engine ptrace-injects `exploit/root_payload.c` into `ueventd`. The payload listens on `127.0.0.1:14444` and provides uid 0.
5. **App handoff.** After `PWN_SUCCESS`, tapping **Assign root** runs the selected SU manager's `libksud.so late-load` for the current KMI; `native/rebirth_su.c` enables `su_compat`. The Shizuku service then verifies `/system/bin/su` and restores permissive SELinux.

The kernel source used for the offsets is the exact NothingOSS commit in the credits. A reboot clears the in-memory root and the late-loaded manager module.

## Install

1. Download `RebirthRoot.apk` from [Releases](https://github.com/xplicit-dev/RebirthRoot/releases) and install it.
2. Start Shizuku and allow access to RebirthRoot (Step 1).
3. Wait for **Device readiness** to reach **Ready to exploit** (Step 2).
4. Tap **Exploit** (Step 3). If it is not ready yet, the **Exploit anyway** dialog explains the risk. A failed attempt requires a reboot.
5. In **Assign root to a manager** (Step 4), choose the SU manager and tap **Assign root**.
6. Once rooted, open **Root terminal** from the bottom tab to type commands.

Shizuku must be running. A reboot clears root. The readiness card is intentionally hidden while a root session is active.

## Build

```sh
./build.sh
```

The exploit source is compiled with the Android NDK via `exploit/build.sh`.

## Credits

- [V4bel/UAR](https://github.com/V4bel/UAR) — Hyunwoo Kim (@v4bel), CVE-2026-143204 research and public PoC.
- [NothingOSS kernel source](https://github.com/NothingOSS/android_kernel_msm-5.10_nothing_sm8475/commit/6315c5776365b6948ed1a2531b0e268c00c16be3) — kernel/symbol reference.
- [spike0en/nothing_archive](https://github.com/spike0en/nothing_archive) — boot-image reference.
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — runtime.
- [Baka-SU/BakaSU](https://github.com/Baka-SU/BakaSU) — SU-manager handoff.

## Disclaimer

For learning and research on devices you own. Rooting may void warranty. Use at your own risk.
