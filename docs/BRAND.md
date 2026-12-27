# Kit visual MDeskV1

| Aset | Pemakaian |
|---|---|
| [Logo biru](brand/mdesk.svg) | Ikon aplikasi, avatar dan header. Kanvas 108 × 108. |
| [Logo monokrom](brand/mdesk-mono.svg) | Isi mengikuti `currentColor` saat SVG dipasang inline. |
| [Logo penyedia AI](providers/README.md) | 11 SVG terpisah beserta kredit dan lisensi. |
| [Banner](brand/cover.png) | Header GitHub 1280 × 462. |
| [Ekspresi](brand/faces.png) | Pratinjau 16 PNG transparan. |

## Ubah tampilan

- [Theme.kt](../app/src/main/java/com/phoneuse/ui/theme/Theme.kt) mengatur warna, ukuran teks dan font. Tema terang memakai latar `#F3F6FC`, teks `#111C35`, aksen `#345FE6`. Tema gelap memakai latar `#0B1224`, teks `#F2F6FF`, aksen `#87B4FF`.
- [HomeContent.kt](../app/src/main/java/com/phoneuse/ui/chat/HomeContent.kt) memuat sapaan, pratinjau avatar dan kartu. Mengetuk avatar di sini hanya mengganti contoh di beranda.
- Untuk mengganti wajah, pertahankan nama berkas di [assets/reactions](../app/src/main/assets/reactions). Gunakan PNG RGBA transparan dengan ruang di tepi. [AvatarReaction.kt](../app/src/main/java/com/phoneuse/overlay/AvatarReaction.kt) memetakan status ke nama berkas. [MalzAvatar.kt](../app/src/main/java/com/phoneuse/ui/avatar/MalzAvatar.kt) mengatur animasi.
- Ikon Android memakai VectorDrawable di [res/drawable](../app/src/main/res/drawable). Setelah mengubah SVG, perbarui lapisan foreground, background, monochrome, dan splash. Gradle tidak mengonversi SVG secara otomatis.

## Pasang logo di halaman web

```html
<img src="docs/brand/mdesk.svg" width="56" height="56" alt="MDeskV1">
```
