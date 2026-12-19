# ANDROID GITHUB AUTO-UPDATER — ROOT CAUSE AUDIT (`docs/UPDATER_AUDIT.md`)

**Target OS:** Android 14–16 / Xiaomi HyperOS (Xiaomi Pad 8 Pro & modern phones)  
**Flavor Isolation:** `github` (`ENABLE_GITHUB_UPDATER = true`, `REQUEST_INSTALL_PACKAGES`) vs. `play` (strictly omitted)

---

## Exact Bugs Identified in Existing Pipeline

### 1. `GitHubUpdater.kt` (`apps/android-tablet/app/src/main/java/com/smartnotes/tablet/updater/GitHubUpdater.kt`)
- **Legacy `Intent.ACTION_VIEW` installer (lines 194–200):** On Android 14–16 and HyperOS, `ACTION_VIEW` with `application/vnd.android.package-archive` frequently fails silently or closes immediately without returning a failure reason (especially on certificate mismatch, downgrade, or HyperOS security prompts).
- **Missing Pre-Install Binary, Package, Version & Signature Validation (lines 161–164):**
  - Only verifies `length >= 50_000L` (50 KB). Does NOT check `> 1_000_000` bytes or ZIP magic bytes (`50 4B 03 04` / `"PK\u0003\u0004"`), so an HTML/JSON error page from GitHub/proxy could pass as a fake APK.
  - Never inspects `PackageManager.getPackageArchiveInfo(...)` to confirm non-null archive, `packageName == context.packageName`, or `archiveInfo.longVersionCode > installedVersionCode`.
  - Never compares `PackageManager.GET_SIGNING_CERTIFICATES` between the downloaded APK and the currently installed package — causing silent Android package conflicts when mixing local `debug` builds vs. GitHub Actions builds signed with an ephemeral keystore.
- **No `PackageInstaller.Session` or `BroadcastReceiver` status reporting:** No `STATUS_PENDING_USER_ACTION` confirmation launch and zero error propagation for `STATUS_FAILURE_CONFLICT`, `INCOMPATIBLE`, `INVALID`, `STORAGE`, `BLOCKED`, or `ABORTED`.
- **No `REQUEST_INSTALL_PACKAGES` auto-resume (lines 178–187):** Opens `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` via raw `context.startActivity(...)` instead of an `ActivityResultLauncher`, requiring manual retry after granting permission.

### 2. `AndroidManifest.xml`, `src/github/AndroidManifest.xml`, `res/xml/file_paths.xml`
- `src/github/AndroidManifest.xml` declares `REQUEST_INSTALL_PACKAGES`, but does **not** register `InstallResultReceiver` (`android:exported="false"`).
- `src/main/AndroidManifest.xml` and `res/xml/file_paths.xml` correctly configure `${applicationId}.fileprovider` and `<cache-path name="apk_updates" path="updates/" />` (kept & verified as secondary fallback).

### 3. `apps/android-tablet/app/build.gradle.kts` & `.github/workflows/release-apk.yml`
- **Ephemeral signing key mismatch:** When `KEYSTORE_BASE64` is absent in GitHub Secrets, each GitHub Actions runner generates a new random `~/.android/debug.keystore`, producing incompatible signatures between consecutive releases (`STATUS_FAILURE_CONFLICT` on in-place update). `build.gradle.kts` must keep clean `signingConfigs` support for a persistent release keystore + clear CI warning when unsigned/ephemeral fallback is active, and `ApkValidator` must immediately diagnose signature mismatches in the UI.
- **Unsafe glob for release APK in `.github/workflows/release-apk.yml`:** `ls .../*.apk | head -n 1` does not explicitly exclude `*-unsigned.apk` or verify the APK contains ZIP magic bytes and `arm64-v8a` compatibility.
- **`versionCode` monotonicity:** Ensure `build.gradle.kts` cleanly accepts `-PversionCode` and `-PversionName` from CI (combining semver + `github.run_number` fallback so every release strictly increases `versionCode`).
- **Stale cached APK path in `WorkspaceViewModel.kt`:** `downloadedApkPath` was not cleared when a newer release check occurred or on validation failure.

---

## Remediation Summary (Etapa 1)
1. Add `ApkValidator` (ZIP magic bytes + `> 1 MB`, `PackageManager.getPackageArchiveInfo`, `packageName` match, `longVersionCode > installedVersionCode`, `GET_SIGNING_CERTIFICATES` SHA-256 comparison) with unit tests in `ApkValidatorTest.kt`.
2. Add `InstallResultReceiver : BroadcastReceiver` (`android:exported="false"` in `src/github/AndroidManifest.xml`) + `PackageInstallEventBus` to handle `STATUS_PENDING_USER_ACTION`, `STATUS_SUCCESS`, and all `STATUS_FAILURE_*` codes with clear UI dialogs.
3. Upgrade `GitHubUpdater` to install via `PackageInstaller.Session` (`MODE_FULL_INSTALL`, `USER_ACTION_REQUIRED` on API 31+, `setAppPackageName`, `fsync`, explicit `PendingIntent` with `FLAG_MUTABLE` on API 31+), with `FileProvider` `ACTION_VIEW` kept strictly as explicit fallback.
4. Wire `ActivityResultLauncher` in `MainActivity.kt` for `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES` with automatic install resume upon return.
5. Harden `build.gradle.kts` (`abiFilters` / universal arm64-v8a support, clean `signingConfigs`, monotonic `versionCode`) and `.github/workflows/release-apk.yml` (explicitly pick signed `app-github-release.apk`, exclude `*-unsigned.apk`, verify ZIP magic header).
