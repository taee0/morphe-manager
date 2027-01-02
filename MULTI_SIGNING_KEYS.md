# Multiple signing keys: development branch

This is an unofficial modified source branch based on Morphe Manager v2.13.0. It is not a ForgePatches patch bundle or an official Morphe release. Do not distribute the unmodified upstream branding as a derivative app; see NOTICE and the upstream README.

Under Settings > Files, Additional signing keys opens a settings page for importing keystores and assigning keys to selected source apps. Apps without an assignment keep using the existing default signer. A missing assigned key stops that app's signing rather than silently switching to another key. Changing an app's signing certificate can prevent updates to an existing installation.

Keep independent backups of your signing keys and passwords. Additional key files and encrypted credentials stay on the device and are excluded from cloud backups and device transfers. Reimport the same key on a new device to restore an assignment. The original default key follows the upstream backup rules.

The debug build is for development. A separately signed build cannot update the official app or read its private files, so installing it does not migrate the existing default key or settings. Export and safeguard any keys before considering a migration. An isolated Android 15 emulator was used to import two synthetic keys, check encrypted password storage, and assign separate apps. Both keys remained available after an app restart. A no-op patch was signed with its assigned key, verified, installed, and launched. A nontrivial patch flow and real-device testing are still needed before release.

For development without GitHub Packages access, check out Morphe's morphe-patcher v2.9.2 in the sibling directory `../morphe-patcher`; the existing Gradle composite-build setting detects it. The focused tests run with `./gradlew :app:testDebugUnitTest --tests '*ExtraSigningKeysTest'`.
