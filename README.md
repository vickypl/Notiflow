# Notiflow — Per-App Notification Scheduler for Android

Notiflow lets you schedule quiet hours, temporary mutes, and "mute until date & time" rules independently for any installed Android application—100% offline and on-device.

## Phase 1 MVP Features
- **Guided Notification-Access Onboarding:** Step-by-step setup (including Android 13+ *"Allow restricted settings"* helper) and live listener health indicator.
- **Per-App & Multi-App Recurring Schedules:** Daily, Weekdays, Weekends, or Custom Days—including overnight schedules across midnight (e.g., `8:00 PM – 8:00 AM`).
- **2-Tap Quick Temporary Mute & Until Date/Time:** Instant `30m`, `1h`, `2h`, `4h`, `8h`, `Until 8 AM` presets or custom calendar date & time picker, with 1-tap **Resume Now**.
- **Dismiss or OS Snooze Behavior:** Choose between silent dismissal (`cancelNotification`) or Android OS hold-and-deliver (`snoozeNotification`), with automatic orphan group-summary cleanup and built-in call/alarm/ongoing-service safety guards.
- **Local Room SQLite Persistence & Reboot Recovery:** Survives app restarts, device reboots (`BOOT_COMPLETED`), and timezone changes with near-zero background battery impact.
- **100% Private & Offline:** Declares no `INTERNET` permission; notification message bodies are never stored or transmitted.

## Downloading & Installing from GitHub Actions
1. Go to the **Actions** tab -> **Build Notiflow APK** -> open the latest green run.
2. Under **Artifacts**, download **`Notiflow-v1.0.0-APK`** and unzip `Notiflow-v1.0.0.apk`.
3. **One-time upgrade note:** If you still have the earlier Stage 0 PoC (`Notiflow PoC`) installed, uninstall it once before installing `Notiflow-v1.0.0.apk` (Stage 0 used an ephemeral CI debug key; v1.0.0+ uses a persistent release signing key so all future updates install seamlessly in place without losing your schedules).
