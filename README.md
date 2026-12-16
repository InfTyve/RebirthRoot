# RebirthRoot

![RebirthRoot app icon](docs/icon.png)

In-memory Android root front end built with Shizuku and optional KernelSU-compatible SU-manager handoff.  
Release: v1.0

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
5. **App handoff.** After `PWN_SUCCESS`, the selected SU manager's `libksud.so late-load` is run for the current KMI; `native/rebirth_su.c` enables `su_compat`. The Shizuku service then verifies `/system/bin/su` and restores permissive SELinux.

The kernel source used for the offsets is the exact NothingOSS commit in the credits. A reboot clears the in-memory root and the late-loaded manager module.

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

The exploit source is compiled with the Android NDK via `exploit/build.sh`.

## Credits

- [V4bel/UAR](https://github.com/V4bel/UAR) — Hyunwoo Kim (@v4bel), CVE-2026-143204 research and public PoC.
- [NothingOSS kernel source](https://github.com/NothingOSS/android_kernel_msm-5.10_nothing_sm8475/commit/6315c5776365b6948ed1a2531b0e268c00c16be3) — kernel/symbol reference.
- [spike0en/nothing_archive](https://github.com/spike0en/nothing_archive) — boot-image reference.
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — runtime.
- [Baka-SU/BakaSU](https://github.com/Baka-SU/BakaSU) — SU-manager handoff.

## Disclaimer

For learning and research on devices you own. Rooting may void warranty and erase data. Use at your own risk.
