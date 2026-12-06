# Ikon Status Bar iOS 27

Dibuat ulang dengan `tools/gen_ios27_status_icons.py`. Geometri DIUKUR dari gambar acuan iOS 27 yang diberikan (batang pil penuh, busur Wi-Fi tebal, baterai tanpa garis tepi dengan kepala segmen lingkaran).

Acuan ukuran: repo `seunghan91/ios27-design-system` (status-bar.md, system-ui.md, spacing.json):
Cellular 17x12pt, Wi-Fi 15x12pt, Baterai 25x12pt, Lokasi 12x12pt.
Repo itu hanya berisi dimensi, tanpa gambar ikon, jadi bentuknya digambar ulang mengikuti proporsi SF Symbols.

- `png/`    PNG putih transparan @4x. Nama sama dengan aset lama sudah otomatis menimpa `res/drawable-nodpi`.
- `svg/`    sumber vektor.
- `vector/` Vector Drawable XML Android (warna putih, bisa diberi `android:tint`).
- `preview.png` lembar pratinjau.

Pemetaan nama: `ios27_signal_N` = `ic_wave_N`, `ios27_signal_sim1_K` = `ic_wave_1_K`, `ios27_signal_sim2_K` = `ic_wave_2_K`,
`ios27_wifi_N` = `sb_wifi_N`, `ios27_battery_frame` = `ic_battery_border_white`, `ios27_location` = `ic_location`,
`ios27_battery_charge_N` = `ic_battery_green_N`, `ios27_bolt_light/dark` = `icon_charging_white/dark`.
