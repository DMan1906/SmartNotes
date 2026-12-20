# Smart Notes — Local Release Signing & GitHub Upload Process (Varianta 2)

## Decizie Arhitecturală (Permanentă)
Pentru ca **Auto-Updater-ul din aplicația Android** (HyperOS / Android 14+) să funcționeze fără erori de tip *„Semnătură incompatibilă”* (`STATUS_FAILURE_CONFLICT`) și **fără a încărca cheia privată în GitHub Secrets**, folosim **Varianta 2 (Semnare 100% Locală + Upload Direct în GitHub Releases)**:

1. **Keystore-ul permanent rămâne exclusiv local (în afara git):**
   - `smartnotes-release.keystore` (RSA 2048-bit, PKCS12, valabil 10.000 de zile, ignorat de `.gitignore`)
   - `apps/android-tablet/keystore.properties` (ignorat de `.gitignore`, citit automat de `apps/android-tablet/app/build.gradle.kts`)
   - **Amprentă permanentă SHA-256:**
     `e572293cf612e8b27d141e8edfb98fd05dd60dc9ee9658e71b1203fb0e8be07f`
     (`CN=Smart Notes, OU=Mobile, O=DMan1906, L=Bucharest, C=RO`)
2. **GitHub Actions (`.github/workflows/release-apk.yml`):**
   - Continuă să ruleze testele unitare și verificarea build-ului la fiecare push.
   - **NU** publică un GitHub Release dacă `KEYSTORE_BASE64` nu este setat — astfel nu poate suprascrie niciodată un release cu un APK semnat cu un `debug.keystore` aleatoriu!
3. **Publicare Release nou (1 singură comandă):**
   1. Incrementează `versionCode` (+1) și `versionName` (ex. `"0.6.3"`) în `apps/android-tablet/app/build.gradle.kts`.
   2. Commit, tag și push:
      ```bash
      git add -A
      git commit -m "release(v0.6.3): descriere"
      git tag -a v0.6.3 -m "Smart Notes v0.6.3"
      git push origin main v0.6.3
      ```
   3. Rulează scriptul automat de build + verificare semnătură + upload GitHub Release:
      ```bash
      python3 scripts/publish_local_release.py
      ```
   Scriptul verifică automat cu `apksigner` că APK-ul are exact amprenta SHA-256 permanentă, creează/actualizează release-ul `vX.Y.Z` pe `DMan1906/SmartNotes` (`make_latest: true`) și încarcă direct `SmartNotes-vX.Y.Z-github.apk` folosind token-ul din `git credential fill` (sau `GITHUB_TOKEN`).

## Prima instalare pe un dispozitiv nou (o singură dată)
Dacă pe tabletă există o versiune veche semnată cu un `debug.keystore` aleatoriu anterior:
1. Dezinstalează o singură dată vechea versiune.
2. Instalează ultimul `SmartNotes-vX.Y.Z-github.apk` de pe pagina GitHub Releases (începând cu **`v0.6.3`**).
3. Din acel moment, **toate versiunile viitoare se actualizează 100% automat direct din aplicație** (Settings → Verifică actualizări → Descarcă & Instalează)!
