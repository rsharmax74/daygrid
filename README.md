[daygrid_readme.md](https://github.com/user-attachments/files/36991736/daygrid_readme.md)
# DayGrid

**DayGrid** ek lightweight, offline-first Android habit aur task tracker app hai jo single-file web UI (`www/index.html`) aur custom Capacitor 8 native Android plugins ke saath banaya gaya hai.

## ✨ Features

* **Spreadsheet-style Habit Grid:** Sticky `#` aur `To Do List` columns, Sunday red highlight, auto-scroll to Today, aur dynamic `←`/`→` Today pill.
* **3-State Cell Cycling:** Tap karke seedha `Empty → Done (✓) → Missed (✕) → Empty` cycle karein.
* **Drag-and-Drop Reordering:** `#` grip handle se drag karein ya task name ko long-press karke order badlein (Pointer Events based, touch-friendly).
* **Native Background Task Reminders:** Android `AlarmManager` aur `NotificationChannel` (`IMPORTANCE_HIGH`) ke saath app band hone par bhi reminder pop-up notifications, boot receiver, aur 12 synthesized Web Audio reminder tones.
* **Reliable Excel (`.xlsx`) & PDF (`.pdf`) Export/Import:** Native `MediaStore.Downloads/DayGrid/` file saving aur Android Share/Open sheet support.
* **In-App APK Updates:** `version.json` + GitHub Releases ke through app ke andar hi live progress bar ke saath APK download aur installer launch.
* **Themes, Palettes & Stats:** System / Dark / AMOLED / Light modes, 8 color palettes + custom accent picker, Monthly Stats, Achievements (`X/8`), aur task-free mini calendar popover.

---

## 📁 Repository Structure

```text
daygrid/
├── .github/
│   └── workflows/
│       └── build-apk.yml          # GitHub Actions CI/CD workflow (Node 22, JDK 21, API 36)
├── native-android/
│   ├── BootReceiver.java          # Restores alarms after reboot/update/time change
│   ├── DayGridNativePlugin.java   # MediaStore Downloads saver, Share sheet, notifications
│   ├── daygrid_update_paths.xml   # FileProvider cache paths (updates/ & exports/)
│   ├── InAppUpdaterPlugin.java    # Stream-downloads release APK & launches installer
│   ├── MainActivity.java          # Registers custom Capacitor plugins
│   ├── ReminderReceiver.java      # Fires system notifications in background
│   ├── ReminderScheduler.java     # AlarmManager scheduling & notification channel
│   └── UpdateFileProvider.java    # Dedicated FileProvider subclass
├── www/
│   └── index.html                 # Complete single-file DayGrid UI (HTML/CSS/JS)
├── version.json                   # Tracks latest versionCode, versionName, apkUrl & notes
└── README.md
```

---

## 🔐 Required GitHub Secrets (Signed Releases)

Seamless in-place in-app APK updates ke liye **Settings → Secrets and variables → Actions → Repository secrets** mein ye 4 secrets add karein:

| Secret Name | Description |
| :--- | :--- |
| `KEYSTORE_BASE64` | `daygrid-release.keystore` ka single-line Base64 encoded text |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Key alias (e.g., `daygrid`) |
| `KEY_PASSWORD` | Key password (usually same as `KEYSTORE_PASSWORD`) |

> **Security Note:** Kabhi bhi `daygrid-release.keystore` ya `keystore_base64.txt` file ko repository ke `Code` tab mein upload na karein. Ise sirf apne private backup mein safe rakhein.

---

## 🚀 Build & Install

1. **`www/`**, **`native-android/`**, **`version.json`**, aur **`.github/workflows/build-apk.yml`** ko `main` branch par commit karein.
2. **Actions** tab mein **`Build DayGrid APK`** run complete hone ka wait karein.
3. **Releases** section (ya Actions **Artifacts**) se **`DayGrid.apk`** download karke Android phone par install karein.
4. App kholne ke baad **Export/Import** icon se:
   * **Notifications & Reminders** mein **Allow / Settings** (aur dikhe to **Allow Exact Alarms**) enable karein.
   * **Test Notification** aur **Export Excel / PDF** test karein.

---

## 🔄 How to Release an Update

1. `www/index.html` (ya `native-android/` files) mein apna update commit karein.
2. `version.json` mein:
   * `versionCode` ko `1` badhayein (e.g., `1` → `2`).
   * `versionName` update karein (e.g., `"1.0.0"` → `"1.1.0"`).
   * `notes` mein changes likhein.
3. Commit karte hi GitHub Actions signed `DayGrid.apk` bana kar **Releases (`latest`)** par publish kar dega, aur installed app mein **Update Available** pop-up aa jayega.
