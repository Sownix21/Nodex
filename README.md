# Nodex

Nodex is a local SSH workspace for Windows and Android. Save a host, open an interactive shell, browse remote files, and follow Linux CPU and memory usage. New installations start with an empty inventory.

[Download Nodex from GitHub Releases](https://github.com/Sownix21/Nodex/releases/latest)

| Platform | Downloads | Workspace |
| --- | --- | --- |
| Windows | Setup EXE or portable ZIP for x64 and ARM64 | Fleet dashboard, PTY, SFTP editing and backups, processes, services, Docker, alerts, sysstat history, encrypted inventory import/export |
| Android 8.0+ | Signed universal APK | Kotlin and Jetpack Compose fleet dashboard, PTY with touch keys, SFTP transfers and editing, live charts, processes, services, Docker, schedules, security, commands and encrypted inventory exchange |

Windows and Android can import encrypted `.zdvault` v2 and `.zdsv` v1 inventories. Both export `.zdsv` for compatibility with earlier Nodex versions.

Both clients support password and private-key authentication. Both clients support SSH config imports and SOCKS5 connections. Monitoring reads Linux counters over SSH. Terminal access can work on hosts without Linux metrics. Android pauses metrics polling in the background. Switching server tabs keeps the current shell open. Enable the foreground session notification to keep connections available when leaving the app, or enable tmux for a shell that can survive reconnection.

## First connection

1. Choose **Add server** on Windows or **Add host** on Android. Enter the hostname, port, and SSH username.
2. Supply a password or select a private key. For an encrypted key, enter its passphrase.
3. Open the host. On Windows, switch to **Pro** to open the full terminal and SFTP workspace. On Android, use **Terminal** or **Files**.

Windows saves credentials in an AES-GCM inventory and uses the OS credential manager for its master key when available. Existing desktop installations can reuse their original vault and host-key records. Android encrypts the inventory using an Android Keystore key and excludes it from OS backup.

## Android workspace

Starting with 0.6.1, the Android package ID is `com.sonix21.nodex`. Android installs it alongside older releases. To transfer profiles, open **Workspace settings → Export encrypted inventory** in the old app and use **Import encrypted inventory** in the new app. Verify the host fingerprint on first connection.

Open the sidebar to switch between the fleet and saved hosts. On tablets the sidebar stays visible. In a server, swipe between pages, scroll the tab strip, or tap the grid at its right edge to jump directly to Terminal, Files, Processes, Services, Docker, or another panel.

Tap the terminal to type. The touch row provides Escape, Tab, interrupt, end-of-input, cursor keys, and paste. Drag vertically to review the session scrollback. The shell stays open while you browse another tab on the same server. A lost network connection opens a new shell after reconnection. Enable **Resume terminal with tmux** in workspace settings to resume the remote session when the host has tmux installed.

The Android security dashboard uses the Windows audit collector and scoring weights. Expand a check to view its evidence and copy the inspection command. History charts CPU and memory from sysstat and reports peak pressure, journal errors and reboots for 1, 7 or 30 days. The stability score appears when all six metrics are available. Both reports can be shared from their toolbar.

The process list supports CPU, resident-memory and PID ordering. The Storage tab shows used, available and total space for each reported storage mount, with the root filesystem first. Remote files can be filtered by name or hidden-file status. The terminal’s resource strip uses the current host’s existing monitoring samples. Tap **Ctrl** before a letter for a control key combination.

Fleet cards and live graphs use samples from connected hosts. Tap a chart to inspect a sample. History reads records already collected by sysstat on the server. Docker, systemd, and crontab actions use the permissions of the connected SSH account.

## Host identity

Windows prefers server key algorithms already recorded for that host and port. New Windows hosts use trust on first use unless you set a verified fingerprint in the profile. Android asks you to verify the fingerprint on first connection and when it changes.

After a rebuild, use your provider's console to check the fingerprint of the key type reported by Nodex. For example, for an Ed25519 host key:

```sh
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub -E sha256
```

On Windows, enter the independently verified value under **Edit server → Host key verification**. On Android, compare it with the value in the verification dialog. An unexpected change should be investigated before connecting.

## Build Windows

Install a Go toolchain compatible with go.mod, Node.js 22, WebView2 and NSIS. From PowerShell:

```powershell
git clone https://github.com/Sownix21/Nodex.git
cd Nodex
go install github.com/wailsapp/wails/v2/cmd/wails@v2.17.1
npm ci --prefix frontend
npm run build --prefix frontend
go test ./...
wails build -platform windows/amd64 -nsis
```

The executable and installer are written to `build/bin`. The portable executable still uses the current Windows account’s vault and requires WebView2.

## Build Android

Install JDK 17, Gradle 8.14.3 and Android SDK platform 36. The Compose app uses the same xterm terminal emulator as Windows. Its terminal assets come from the locked frontend dependencies.

```sh
npm ci --prefix frontend
gradle -p android :app:assembleDebug
```

## Releases

Push a version tag such as `v0.6.1` to trigger GitHub Actions. The workflow runs the desktop checks, builds both Windows architectures, verifies the signed Android package and exercises its SSH terminal and SFTP browser on an emulator, and publishes the downloads with SHA-256 checksums. The Android release job reads the PKCS12 keystore from the `NODEX_KEYSTORE_B64` Actions secret and its password from `NODEX_KEY_PASSWORD`. Keep the signing key for future Android updates and increment the Android version code for each release. Manual workflow runs also build the existing macOS and Linux packages.

Nodex is distributed under the [MIT license](LICENSE). Bundled fonts and dependencies retain their respective licenses.
