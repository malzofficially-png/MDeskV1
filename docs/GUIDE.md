# Cara guna MDeskV1

[Beranda](../README.md) · [Aset](BRAND.md) · [Rilis](https://github.com/malzofficially-png/MDeskV1/releases)

## 1. Pasang dan cek versi

Buka **Releases → Assets** di GitHub. Pilih APK untuk Android 11 atau lebih baru. File ZIP berisi proyek untuk pengembang. Periksa nama versi dan checksum yang disertakan. Gunakan perangkat uji untuk build debug. Jika sudah ada aplikasi dengan ID `com.phoneuse`, Android dapat menolak APK yang ditandatangani dengan kunci berbeda. Simpan data penting sebelum mengganti instalasi.

## 2. Sambungkan model

Buka **Settings**. Di bagian atas, pilih akun yang tersedia. Untuk layanan berbasis API, masukkan kunci milikmu di kolom penyedia lalu ketuk **Save**. Jika memakai **Other**, pilih preset dan cek alamat tujuan sebelum memasukkan kunci. Sesudah beralih server, masukkan kunci khusus server baru. Jangan menaruh kunci di alamat atau pesan chat.

Di **AI → Default model**, pilih model. Uji dengan *“Jelaskan kenapa langit biru dalam dua kalimat.”* Status **Saved** menunjukkan pengaturan tersimpan. Jawaban atas pesan uji membantu memastikan koneksi benar-benar berfungsi.

## 3. Kenali beranda

- Ketuk avatar untuk melihat contoh ekspresi. Pratinjau ini tidak menyalakan mikrofon.
- Ketuk salah satu kartu, baca dan ubah teksnya sebelum mengirim. Untuk mencoba tanpa memberikan akses file, tulis pertanyaan biasa.
- Gunakan **Continue** untuk membuka kembali percakapan terakhir. Untuk mengganti tema, cari **Theme** di Settings.
- Panduan ringkas versi 1.1 tersedia di **Settings → MALZ → Cara guna**.

## 4. Bicara dengan MALZ Live

Pilih **Settings → MALZ → MALZ Live**. Pilih bahasa dan mulai dengan **Ketuk untuk bercakap**. Pilihan bahasa mengikuti dukungan mesin suara di perangkat. Izinkan mikrofon untuk suara dan notifikasi untuk kontrol sesi. Jika mesin lokal tidak tersedia, cek paket bahasa di ponsel sebelum memutuskan apakah akan mengizinkan pemrosesan suara oleh mesin sistem.

| Mode | Cara pakai |
|---|---|
| Ketuk untuk bercakap | Tekan **Mulakan Live**, lalu **Cakap** untuk satu pertanyaan. |
| Hey Malz | Latih frasa tiga kali di tempat tenang. Mulai sesi, ucapkan “Hey Malz”, lalu tunggu **Mendengar**. Pemicu bisa salah mengenali suara. |
| Sembang berterusan | Memerlukan Android 13+ dan mesin yang kompatibel. Ucapan orang sekitar juga bisa terdeteksi. Gunakan di tempat privat. |

Saat Live, **Jeda mic** menghentikan pendengaran sementara. **Hentikan Live** menutup sesi dan mengosongkan konteks suara. Hingga enam pertukaran terakhir dapat ikut dikirim ke model. Hentikan sesi sebelum mengganti akun. Percakapan Live menjawab pertanyaan, sedangkan tugas yang mengoperasikan layar dimulai dari chat.

Untuk bubble, aktifkan layanan aksesibilitas MDeskV1 hanya setelah memahami izinnya. Saat Live aktif, tekan Home dan ketuk avatar untuk membuka atau mengecilkan panel. Jika tidak butuh bubble, baca jawaban di layar Live.

## 5. Kalau ada kendala

| Gejala | Yang perlu dicek |
|---|---|
| Muncul HTML atau halaman login | Gunakan alamat dasar API dari penyedia. Contohnya, preset OpenRouter memakai `https://openrouter.ai/api/v1/`. Jangan menambahkan `/v1/` lagi jika sudah ada. |
| Model kosong | Pastikan server mendukung daftar model. Masukkan ID model manual bila tersedia. Periksa juga izin akun. |
| 401 atau 403 | Pastikan kunci untuk server yang dipilih masih berlaku dan akun memiliki izin model. |
| Model lokal tidak menjawab | Pastikan server aktif dan model sudah dimuat. HTTP dibatasi ke localhost, 127.0.0.1 dan host emulator 10.0.2.2. |
| Mic diam | Cek izin, paket bahasa, indikator mic dan aplikasi lain yang sedang merekam. Uji mode Ketuk dahulu. |
| Avatar di beranda tidak berubah ketika diketuk | Cek versi aplikasi. Pratinjau ekspresi tersedia mulai 1.1.0. |
| Bubble tidak muncul | Periksa status sesi, aksesibilitas dan apakah panel tugas lain sedang terbuka. |

Untuk melaporkan masalah, sertakan versi Android, nama APK, mode, langkah dan hasil yang diharapkan. Hapus data pribadi dari tangkapan layar.
