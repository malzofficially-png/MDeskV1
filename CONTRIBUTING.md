# Kontribusi

1. Fork dan buat branch kecil dari `main`. Baca [cara build](README.md#build).
2. Untuk perubahan UI, cek tema terang dan gelap, layar 320 dp, teks 130%, serta panel layar lebar. Sertakan tangkapan layar dengan data contoh.
3. Jalankan `sh tools/check-live.sh`, lalu `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`. Catat tes yang belum sempat dijalankan.
4. Buka pull request berisi masalah, perubahan, langkah reproduksi, dan hasil uji. Sertakan lisensi untuk aset baru.

Jangan commit API key, token login, file lokal Android Studio, rekaman suara, data percakapan, atau kunci penandatanganan. Gunakan server tiruan dan akun uji. Pertahankan dialog konfirmasi tindakan, kontrol berhenti, dan indikator penggunaan mikrofon.
