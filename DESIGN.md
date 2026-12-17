# DESIGN.md (INDOF1 Android App)

Arah desain aplikasi Android **INDOF1** diturunkan langsung dari sistem desain halaman web resmi `https://indof1.my.id` (**APEX // STREAM**, Swiss Broadcast, Sharp Industrial Geometry).

## Design Read & Dials

> Reading this as: Native Android WebView shell (loading splash, top route-sweep progress, and offline recovery overlay) for Indonesian Formula 1 streaming viewers (`indof1.my.id`), in the APEX // STREAM Swiss Broadcast sharp-industrial style, dial ENERGY 2 / RHYTHM 2 / MOTION 2.

Dial: `ENERGY 2 / RHYTHM 2 / MOTION 2`

## Token Warna (`colors.xml`)

| Token | Nilai | Peran & Alasan |
|---|---|---|
| `indof1_bg_obsidian` | `#050506` | Latar dasar aplikasi, WebView, dan system bars agar transisi ke halaman web `indof1.my.id` mulus tanpa garis perbedaan warna. |
| `indof1_surface_titanium` | `#0C0D10` | Permukaan panel utama (kartu offline), memberi elevasi visual tenang tanpa drop shadow berat. |
| `indof1_surface_ash` | `#15171C` | Permukaan kontrol sekunder (track progress, tag status, tombol ghost) untuk membedakan elemen interaktif dari latar. |
| `indof1_border_hairline` | `#1AFFFFFF` | Garis batas `1dp` presisi (`rgba(255,255,255,0.10)`) selaras dengan garis pemisah grid Swiss web. |
| `indof1_border_control` | `#38FFFFFF` | Garis batas tombol sekunder (`rgba(255,255,255,0.22)`) agar batas kontrol terbaca jelas. |
| `indof1_text_primary` | `#F4F4F5` | Teks utama dan wordmark `INDO` (kontras ~18.9:1 di atas obsidian). |
| `indof1_text_secondary` | `#A1A1AA` | Teks deskripsi, status loading, dan label `STREAM` (kontras ~7.9:1 di atas obsidian, lolos WCAG AA). |
| `indof1_text_meta` | `#8E8E98` | Teks metadata teknis (`indof1.my.id`, pemisah `//`) dengan kontras ~6.1:1 di atas obsidian (lolos WCAG AA 4.5:1 untuk teks kecil). |
| `indof1_red` | `#E10600` | Aksen tunggal (one deliberate accent): pilar brand, huruf `F1`, pengisian progress bar, garis atas kartu offline, dan CTA utama. |
| `indof1_red_pressed` | `#C40500` | State tekan tombol utama selaras dengan `--red-hover` web. |

## Tipografi (`res/font/`)

- **Display**: `Space Grotesk Bold` (`space_grotesk_bold.ttf`) untuk wordmark `INDOF1` dan judul utama, selaras dengan `--font-display` web.
- **Body**: `Plus Jakarta Sans` (`regular`, `semibold`, `bold`) untuk teks status, deskripsi, dan label tombol, selaras dengan `--font-body` web.
- **Mono / Telemetri**: `IBM Plex Mono` (`regular`, `semibold`, `bold`) untuk `// STREAM`, persentase loading (`tabular`), status tag, dan domain footer, selaras dengan `--font-mono` web.

## Keputusan Visual (R-31)

- **Warna**: Menggunakan permukaan obsidian-titanium-ash dengan 1 aksen merah `#E10600` karena langsung mewarisi identitas `indof1.my.id` tanpa warna biru-ungu/glow generik.
- **Motif Identitas**: Memakai pilar merah vertikal (`brand-pillar`) + `INDOF1 // STREAM` dengan `baselineAligned="true"` dan `includeFontPadding="false"` agar posisi logo terkunci presisi di tengah layar di semua ukuran perangkat.
- **Geometri & Radius**: Sudut tajam `2dp`-`3dp` pada tombol, tag status, dan kartu mengikuti `--radius-sm`/`--radius-md` web dan menghindari bentuk pill seragam.
- **Gerak & Kurva**: Koreografi satu kali saat masuk dan keluar menggunakan `PathInterpolator(0.16f, 1f, 0.3f, 1f)` (identik dengan `--ease` web) serta progress bar berinterpolasi halus (`0..1000`), berhenti total dan langsung tampil bersih bila reduced motion sistem aktif.
- **Spacing**: Whitespace obsidian lega memisahkan fokus utama (brand lockup) dari track progress dan footer agar setiap elemen punya ruang bernapas.
