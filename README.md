# MasterCode
Editor GitHub open source untuk Android, by [AdityaDevID](https://github.com/AdityaDevID). Tanpa server: aplikasi hanya terhubung ke api.github.com.

## Build
1. Upload isi folder ini ke repo (branch `main`).
2. Buat secret `GH_PAT` (fine-grained, repo ini, Secrets: Read and write) dan `GH_REPO` (`user/repo`).
3. Actions → Build APK → APK ada di halaman Releases. Keystore dibuat sekali lalu disimpan sebagai secret.

Wajib mencantumkan AdityaDevID bila rebuild (lihat LICENSE).

Terminal memakai proot (GPL-2.0, dari Termux) dan Alpine Linux. Hanya HP arm64.
