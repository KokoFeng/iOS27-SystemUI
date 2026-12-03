# iOS27-SystemUI
Status bar + home indicator + gesture ala iOS untuk Android 9+ (minSdk 28).
- Ikon status bar: paket PNG dari user; font jam: Inter SemiBold (OFL, lihat INTER_LICENSE.txt)
- Build resmi: GitHub Actions membuat kunci tanda tangan sekali (disimpan di cache GitHub) dan menanam hash sertifikatnya ke aplikasi.
  Aplikasi yang ditandatangani kunci lain akan menampilkan peringatan dan tidak bisa dipakai.
- Build developer (AndroidIDE, assembleDebug): pemeriksaan tanda tangan dilewati.
