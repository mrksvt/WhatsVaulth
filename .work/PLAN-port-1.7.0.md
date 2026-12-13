# PLAN - Port WaEnhancer 1.7.0 (08fcba65..88f9e7dc)

Target: port upstream 1.6.8/1.6.9/1.7.0 ke fork `com.mrksvt.waen` tanpa menghapus anchor DexKit lama.
Sumber kebenaran: `.target/upstream` (origin/master `88f9e7dc`).

## Work Packages

- [x] WP-1 Core 2.26.48 compatibility: `StatusItemWpp.from` terima FStatus/FMessage langsung, fallback scheme/provider, `DexKitManager` buka dari memori, `getMethodOrNull`, `initWithPath(path, loader)`.
- [x] WP-2 WppCore/FStatusWpp/ChatLimit/HookBL/Utils/CustomView sync Plus (`ddce7ee2`), termasuk `ThreadLocal` revoke-all ChatLimit.
- [x] WP-3 Monet lanjutan (`1bff7b69`, `20b81fdd`, `c61ec083`): `ThemeProperties`, `BubbleColorSettings`, `ChatInfoTheme`, `ConversationBackgroundColors`, `MonetWallpaperColors`, `WallpaperDrawableFields`, wallpaper default.
- [x] WP-4 Voice note DTX off, status expiry dua baris, marquee pendek, SeenTick status yang tampil (`dcfdb585`, `7ac20a5e`).
- [x] WP-5 HideTabs mode label bottom bar (`154655aa`) + FloatingBottomBar FAB/clip (`6846ef95`).
- [x] WP-6 MediaQuality HD gate (`4823ecaa`), StatusDownload dari `status.db` + folder media (`089cbf3c`).
- [x] WP-7 AntiRevoke: LID/phone store + missed revoke (`192ebc19`), toast scope (`d7861aaa`).
- [x] WP-8 HideSeen stanza writer removal + phone contact lookup (`ce72d67f`, `0bc555c9`).
- [x] WP-9 ShowEditMessage timestamp field (`bfcefa1b`).
- [x] WP-10 JumpFirstMessage menu + tombol (`2515c942`).
- [x] WP-11 Tasker own-sent events (`f8853e52`, `c1660de2`).
- [x] WP-12 HideLauncherIcon (`c2036eb7`).
- [x] WP-13 TickReceiptInfo + DownloadCoverPhoto (`6806e97c`).
- [x] WP-14 Docs: `changelog.txt`, `FeaturesGap.md`, versionCode 16 / 1.7.0.
- [x] WP-15 Build gate: `compileWhatsappDebugKotlin` dan `assembleWhatsappDebug` PASS (offline).
- [x] WP-16 Uji runtime di perangkat (WA 2.26.49.6, W4B 2.26.46.8): 83 plugin termuat tanpa error, label bottom bar dan TickReceiptInfo terverifikasi, DB AntiRevoke v17. Perbaikan: fallback superclass `setLabelVisibilityMode` dan fallback DexKit `getPeerJid()`.

## N/A

`f6d7b721`, `2996e6fb`, `c634115c`, `955bf005`, `b3184915`, `3fb5af7e`, `78122b35`, `f7089637`, `7c0dbd06`, `8fcc9d81`, `d9590527`, `ecfadcc6`, `88f9e7dc`.

## Risiko

- Hook baru sudah diuji runtime dasar; alur UI penuh (DownloadCoverPhoto, JumpFirstMessage, Tasker) tetap perlu uji manual lanjutan.
- Refactor listener Plus sengaja tidak diambil karena translator wrapper fork bergantung pada hook `setAdapter`.
- AntiRevoke DB naik ke versi 17; migrasi memakai `runCatching` agar instalasi lama tidak crash.
