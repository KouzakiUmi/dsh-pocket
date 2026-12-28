# DSH Pocket

[简体中文](README.md) · [Download the Android arm64 APK](https://github.com/KouzakiUmi/dsh-pocket/releases/latest)

DSH Pocket is an independent Android project maintained by KouzakiUmi. It began as an unofficial modification of DSH Go 2.1.0 and subsequent updates by ccch1mneyyy and contributors. Pocket maintains the native Android client independently. Its [Core migration](docs/design/dsh-040-rc1.md) draws on the RC1 runtime and protocol changes in DSH Go. Builds, signing and the update channel are maintained here. The project uses [AGPL-3.0](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md).

## Development

The Android app uses Kotlin and Compose for the app shell, conversations, settings and connections. The Android app builds directly from [app/android](app/android) and [native/](native/). The [migration record](docs/design/android-flutter-parity.md) tracks behavior against the [2.3.25 Flutter release](https://github.com/KouzakiUmi/dsh-pocket/tree/147aa2cb0432c69e678ed608d8173fd7db259c33). The package ID, signing certificate and update channel remain unchanged. Back up any unsent drafts, wait for running tasks to finish and install the signed arm64 APK over the existing app without clearing its data.

The [Flutter reference branch](https://github.com/KouzakiUmi/dsh-pocket/tree/reference/flutter) is kept only for historical behavior comparison and no longer tracks upstream changes. The [2.2.1 baseline](https://github.com/KouzakiUmi/dsh-pocket/tree/reference/flutter-2.2.1) records the state before the switch.

## Running Pocket

This build uses Core 0.4.0-rc.1 and Node 26.15.0. The package ID is `io.github.kouzakiumi.dsh_pocket`. Data is separate from DSH Go. Keep your existing installation until your data migration has been verified.

Pocket opens in Work by default and focuses on productive work: main chat, agents, phone control, models and voice. Tavern, Workshop, the companion room, pets and Whale Island entertainment have been removed. The Hive cross-device agent and room UI is retained. Existing data directories and backups are kept, but removed features no longer have entries.

Supported hosts can use Claude Code, Codex and ACP backends, including a [standalone Agent Host](runtime/agent-host/README.md) over SSH. External backends have their own setup, credentials and billing. The default DSH chat needs none of them.

Subagents and agent teams let agents divide tasks or work independently on one host or across paired devices. Set permissions per member and check who can receive messages and files before sending them. Cross-device collaboration requires a compatible Agent Host. Custom external agent channels are configured separately from the Unified Router plugin; Pocket does not automatically import plugin credentials.

In **Manage agents**, choose OpenCode or Qwen Code. Tap **Run in the terminal**, review the command and press Enter. Return after installation to check again, or tap **Check again**. Use **Sign in** to open the terminal instructions. OpenCode offers a provider picker. Qwen Code prompts on startup. Use `/auth` inside the CLI if a chat opens. Never paste credentials into a chat.

On the local host you can launch sign-in for Qwen Subscription or OpenCode and open or copy supported links. When creating a model channel, choose Import from DSH, match a credential identifier to the API endpoints, select agents and confirm. Check the destination domains carefully. The channel receives a copy. Changes to the original credential do not sync.

To install Codex, open **Manage agents**. If npm succeeds but Pocket cannot detect the command, Pocket explicitly installs the native package for your platform and checks again. After installing or upgrading with `npm install -g @openai/codex` in the Pocket terminal, tap **Check again**. Confirming removal uninstalls Codex from the local default global npm directory and keeps credentials, settings and sessions.

PRoot is the default. Android 10 and later support optional tawcroot for normal non-Root launches. The Linux environment includes Git, GitHub CLI, C/C++, Python and Node.

New web profiles include Unified Router, Subusage and Prompt ZH offline. After an APK upgrade, the next normal local engine start updates the unmodified bundled set offline, preserving settings and enablement. Removed, edited or manually upgraded sets are not overwritten. Recovery mode skips both installation and updates.

If installing other plugins put your local profile under pnpm management, open a plugin under **Plugins → Installed**. For a verified older bundled copy, choose **Update to bundled version** → **Run in the terminal**. Review the command and press Enter. DSH updates the exact version and lockfile online. Once complete, let tasks finish before restarting the local engine.

To use KernelSU, keep Root launch off, export the guardian ZIP from Settings → Diagnostics → Developer options, install the module in KernelSU, reboot, grant DSH Pocket access and then enable Root launch. Exporting alone does not install the module. Save your work before installing an update.

## One device login for Git and gh

Use the local Git and gh account in Settings to authorize GitHub once. Bind again here after upgrading from the original app-only login. Once the normal engine is running, the terminal and local agents can use `gh` and HTTPS Git operations on `github.com` and `gist.github.com` without a second login. SSH, commit identity and other hosts keep their own settings.

The requested scopes are `repo`, `read:org` and `workflow`. Only authorize tasks you trust with your private repositories and workflows. The app uses Android secure storage and supplies credentials on demand without writing tokens to Git or gh configuration in the rootfs. Explicit `GH_TOKEN` or `GITHUB_TOKEN` values take precedence. Custom gh executables and existing system Git configurations are preserved and may require manual setup.

Sign out in the same screen to stop new requests for credentials. This does not invalidate credentials already handed to running processes or configured separately. Recovery mode does not serve credentials. To revoke an existing grant, visit [GitHub OAuth settings](https://github.com/settings/applications).

## Development and releases

For Linux x86_64, use JDK 17, Python 3.11 or later, Node.js, npm, curl, Android SDK 36, Build Tools 36.0.0 and NDK 28.2.13676358. Set `ANDROID_HOME` and accept the SDK licenses.

```sh
python3 -I tooling/test_pocket_release.py
python3 -I tooling/test_pocket_github_cli.py
bash tooling/build-pocket.sh
```

The build downloads the [pinned APK](tooling/pocket-bootstrap.json) from this repository or reads the same file from `POCKET_BOOTSTRAP_APK`. It verifies SHA-256 before extracting the r26 runtime layers and four JNI libraries. The r30 engine layer replaces the donor Core and bridge using the locked dependencies and checked-out sources. The local build uses a temporary signing key unless `DSH_ROOT_KEY_PROPERTIES` points to your own configuration outside the repository. Output goes to `app/build/app/outputs/apk/arm64/release/app-arm64-release.apk`.

Local builds use the [baseline plugin lock](tooling/pocket-plugins/package-lock.json). CI checks the three upstream npm `latest` tags once per build and selects newer stable releases compatible with the bundled DSH and Node.js. A prerelease, deprecated or incompatible candidate keeps the compatible baseline. Source, integrity, dependency or license violations fail the build. The selected versions appear in the job summary and the exact snapshot is archived as `plugin-lock-<run_id>` without writing to the branch. Set `POCKET_PLUGIN_SNAPSHOT` to a new output directory to opt in locally.

The [workflow](.github/workflows/pocket.yml) builds a test package on manual dispatch. After the bootstrap release, a push to main builds, signs and publishes a single `dsh-pocket-<version>-arm64.apk` asset tagged `v<version>+<build>`. Only the separate signing job uses the Actions secrets `POCKET_SIGNING_KEY` (Base64 PKCS12 with alias pocket) and `POCKET_SIGNING_PASSWORD`. The publication job checks the main revision and GitHub's reported digest.
