# Smart Notes — Project Rules for AI Agents (`AGENTS.md`)

Acest fișier este citit automat la începutul fiecărei conversații viitoare pe acest proiect.

## 1. Regulă Permanentă: Build Local Semnat & Publicare APK pe GitHub (Varianta 2)
- **După fiecare modificare/fix/upgrade al aplicației Android, agentul trebuie mereu să:**
  1. Incrementeze `versionCode` (+1) și `versionName` (ex. `0.6.3` → `0.6.4`) în `apps/android-tablet/app/build.gradle.kts`.
  2. Facă commit + `git tag -a vX.Y.Z` + `git push origin main vX.Y.Z`.
  3. Construiască și să publice APK-ul **semnat LOCAL** direct pe GitHub Releases rulând:
     ```bash
     python3 scripts/publish_local_release.py
     ```
- **NU cere și NU folosi GitHub Secrets pentru keystore!** Utilizatorul a ales explicit **Varianta 2** (keystore-ul permanent rămâne exclusiv pe mașina locală, în afara git):
  - Keystore local permanent (ignorat de `.gitignore`): `smartnotes-release.keystore`
  - Config local Gradle (ignorat de `.gitignore`): `apps/android-tablet/keystore.properties`
  - Certificat SHA-256 permanent verificat automat înainte de upload:
    `e572293cf612e8b27d141e8edfb98fd05dd60dc9ee9658e71b1203fb0e8be07f` (`CN=Smart Notes, OU=Mobile, O=DMan1906, L=Bucharest, C=RO`)
- **NU lăsa GitHub Actions să publice release-uri semnate cu `debug.keystore` aleatoriu:** `.github/workflows/release-apk.yml` rulează doar teste/CI și NU publică GitHub Release dacă `KEYSTORE_BASE64` lipsește — publicarea release-urilor pe `DMan1906/SmartNotes` se face strict prin `scripts/publish_local_release.py` ca toate versiunile să aibă exact aceeași semnătură și Auto-Updater-ul Android să funcționeze 100% automat!

## 2. Convenții Tehnice ale Proiectului
- Nu există script `./gradlew` în `apps/android-tablet`; folosește binar-ul de sistem `gradle -p apps/android-tablet ...`.
- Modul `:app` are două flavor-uri (`github` cu Auto-Updater activ și `play` fără `REQUEST_INSTALL_PACKAGES`). Folosește task-uri specifice de flavor: `:core-engine:test :app:testGithubDebugUnitTest :app:assembleGithubDebug :app:assembleGithubRelease`.
- Păstrează intacte toate fix-urile critice verificate pe Xiaomi Pad 8 Pro: GPU AGSL zoom-out, O(1) `activeStrokeBitmap` + `TiledCanvasCache` 512×512, Two-Phase 120Hz Precision Eraser, Lasso geometry-cache invalidation, 4-layer palm rejection, Focus Pen Pro bus, Shape Snap ascuțit, Notebook clipping, WindowInsets, Backspace.
- Vezi detalii complete despre fluxul de release în `docs/RELEASE_PROCESS.md`.
