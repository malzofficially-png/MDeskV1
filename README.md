<p align="center"><img src="docs/brand/cover.png" alt="MDeskV1 · Ketik pertanyaan atau mulai bicara." width="100%"></p>

<p align="center">
  <a href="https://github.com/malzofficially-png/MDeskV1/releases"><b>Unduh APK</b></a> ·
  <a href="https://github.com/malzofficially-png/MDeskV1/archive/refs/heads/main.zip"><b>Unduh source ZIP</b></a> ·
  <a href="docs/GUIDE.md"><b>Cara guna</b></a> ·
  <a href="docs/BRAND.md"><b>Logo & aset</b></a>
</p>

# MDeskV1 · Asisten AI Android dari MALZ

**English quick start** — MDeskV1 is an Android 11+ AI assistant with text chat, live voice input and 16 expressions. Check the [preview release](https://github.com/malzofficially-png/MDeskV1/releases/tag/v1.1.0-preview.1) for the exact build. Connect your own model provider and try text chat first. Live speech recognition supports Malay, Indonesian and English. Review microphone and accessibility permissions before enabling them. Provider fees may apply.

MDeskV1 adalah asisten AI untuk **Android 11 ke atas**. Ketik pertanyaan, bicara dengan MALZ Live, atau minta bantuan untuk tugas di ponsel. Kamu memilih model dan akun yang digunakan. Aplikasi ini tidak menyertakan kunci API atau kredit layanan.

**Versi 1.1.0** membawa beranda dengan sapaan sesuai waktu, pratinjau ekspresi, pilihan prompt yang bisa diedit, tema biru terang dan gelap, serta panduan berbahasa Melayu. Menu utama masih memakai bahasa Inggris atau Korea. Pilihan BM, ID dan EN di Live mengatur pengenalan suara.

> **Untuk pengujian.** Periksa versi sebelum mengunduh. `MDeskV1.apk` adalah APK awal 1.0.0. Berkas berlabel debug memakai tanda tangan uji. Jika Android menolak pembaruan, simpan data penting dan cek tanda tangan lebih dulu.

## Coba dalam tiga langkah

1. **Pilih AI.** Buka **Settings**, pilih akun atau penyedia, lalu sambungkan. Untuk API, isi kunci sendiri dan tekan **Save**. Di **AI → Default model**, pilih model yang tersedia.
2. **Kirim pesan pertama.** Kembali ke beranda. Coba *“Buatkan jadwal belajar 30 menit dengan satu jeda.”* Mengetuk kartu hanya mengisi kolom pesan. Kamu bisa mengeditnya sebelum mengirim.
3. **Coba suara.** Buka **Settings → MALZ → MALZ Live**. Pilih **Ketuk untuk bercakap → ID → Mulakan Live**. Beri izin mikrofon saat diminta, lalu tekan **Cakap**. Tekan **Hentikan Live** saat selesai.

[Petunjuk lengkap, izin, dan solusi saat gagal terhubung →](docs/GUIDE.md)

## Pilih model

[![Logo OpenAI, Claude, Gemini, Grok, OpenRouter, Groq, Mistral, Together, DeepSeek, Ollama dan LM Studio](docs/brand/providers.svg)](docs/providers/README.md)

| Pilihan | Cara menyambungkan |
|---|---|
| ChatGPT atau OpenAI | Pilih **ChatGPT subscription** jika akun mendukung, atau **OpenAI API key**. |
| Claude, Gemini, Grok | Pilih tab penyedia dan simpan kunci API masing-masing. |
| OpenRouter, Groq, Mistral, Together, DeepSeek | Pilih **Other**, lalu ketuk preset. Periksa alamat API dan pilih model. |
| Ollama, LM Studio | **Other** menyediakan preset lokal. Alamat `localhost` menunjuk ke ponsel itu sendiri. Untuk komputer lain gunakan server HTTPS yang kamu kelola. |

Pilihan di atas tersedia di kode. Dukungan alat, gambar, biaya, dan kuota bergantung pada model serta akun. Untuk tugas di layar, pilih model yang mendukung pemanggilan alat. [Unduh logo SVG satu per satu](docs/providers/README.md).

## Kenali ekspresi MALZ

![Enam belas ekspresi avatar MALZ beserta nama berkas](docs/brand/faces.png)

Ketuk wajah di beranda untuk melihat semua ekspresi. Saat Live, ekspresi mengikuti status sesi dan kata tertentu dalam jawaban. Periksa indikator **MIC AKTIF** untuk mengetahui kapan aplikasi merekam. Gerakan bisa dikurangi di **MALZ Live → Tetapan suara dan bubble → Kurangkan gerakan**.

## Privasi dan kontrol

- Mulai dengan chat biasa. Aktifkan aksesibilitas hanya jika perlu bantuan mengoperasikan layar atau menampilkan bubble. Layanan ini dapat membaca isi layar dan melakukan tindakan di aplikasi lain.
- Teks, transkrip dan konteks yang dipilih bisa dikirim ke penyedia model. Enjin suara sistem dapat memproses audio di cloud. Hindari layar berisi kata sandi, OTP, atau data pribadi.
- Gunakan **Jeda mic** untuk jeda sementara dan **Hentikan Live** untuk menutup sesi. Periksa setiap konfirmasi tindakan. [Panduan laporan keamanan](SECURITY.md).

## Build

Gunakan JDK 21, Android SDK dengan platform 37 dan Gradle Wrapper dari repo ini. ID aplikasi `com.phoneuse`, minSdk 30, targetSdk 36.

```sh
git clone https://github.com/malzofficially-png/MDeskV1.git
cd MDeskV1
chmod +x gradlew
sh tools/check-live.sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :app:lintDebug
```

APK lokal muncul di `app/build/outputs/apk/debug/app-debug.apk`. Cek hasil build yang dijalankan di [GitHub Actions](https://github.com/malzofficially-png/MDeskV1/actions/workflows/android.yml). Untuk distribusi rilis, gunakan kunci penandatanganan sendiri di luar repo.

## Ikut mengembangkan

[Kontribusi](CONTRIBUTING.md) · [Kode Android](app/src/main/java/com/phoneuse) · [Aset dan tema](docs/BRAND.md) · [Logo MDeskV1 SVG](docs/brand/mdesk.svg) · [Versi monokrom](docs/brand/mdesk-mono.svg)

Dikembangkan dari [OpenPhoneUse](https://github.com/joungminsung/openphoneuse) oleh joungminsung. Kode proyek menggunakan [lisensi MIT](LICENSE). Ikon penyedia berasal dari [Lobe Icons](https://github.com/lobehub/lobe-icons) dengan [lisensi terpisah](docs/providers/LICENSE). Merek tetap milik pemiliknya masing-masing. Proyek komunitas ini tidak mewakili penyedia AI.

## Download APK

**[Unduh MDeskV1 1.1.0 untuk Android 11+ · 35,74 MiB](https://github.com/malzofficially-png/MDeskV1/releases/download/v1.1.0-preview.1/MDeskV1-1.1.0-debug.apk)**

Versi prarilis ini memakai tanda tangan debug. [Build, unit test, dan lint](https://github.com/malzofficially-png/MDeskV1/actions/runs/52132657182) lulus. Pengujian di perangkat fisik belum dilakukan.

[Source ZIP 1.1.0](https://github.com/malzofficially-png/MDeskV1/releases/download/v1.1.0-preview.1/MDeskV1-Source.zip) · [APK awal 1.0.0](https://github.com/malzofficially-png/MDeskV1/releases/download/v1.1.0-preview.1/MDeskV1.apk) · [Panduan penggunaan](docs/GUIDE.md) · [Cek SHA-256 di Assets](https://github.com/malzofficially-png/MDeskV1/releases/tag/v1.1.0-preview.1)

---

[MALZ OFFICIAL](https://github.com/malzofficially-png) · [Laporkan masalah](https://github.com/malzofficially-png/MDeskV1/issues) · [Proyek lain](https://github.com/malzofficially-png?tab=repositories)
