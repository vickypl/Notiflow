# Notiflow — Stage 0 Technical Spike & Risk Validation Guide

This project implements **Stage 0 (Gatekeeper Milestone)** from the implementation plan: a focused, zero-bloat Android test harness designed solely to validate **notification interception, dismissal latency, OS snoozing, grouped notifications, ongoing/foreground-service resistance, and hybrid DND behavior** before investing in the Room database and multi-screen scheduling UI.

---

## 1. Getting the APK (GitHub Actions or Local Build)

### Option A — Download Prebuilt APK from GitHub Actions (No Local SDK Needed)
1. Open your GitHub repository -> **Actions** tab -> **Build Notiflow APK** workflow.
2. Open the latest green workflow run and scroll down to **Artifacts**.
3. Download **`Notiflow-Stage0-PoC-APK`** (unzip it to get `Notiflow-Stage0-PoC-debug.apk`) and install it on your Android phone.

### Option B — Local Build Prerequisites
- **JDK:** Java 17+ (JDK 20 detected on this machine at `C:\Program Files\Java\jdk-20`).
- **Android SDK (`API 35`):** Install **Android Studio** (or the Android Command-Line Tools with `platforms;android-35` and `build-tools;35.0.0`) and either:
  - Open `D:\cloude\Notiflow` directly in Android Studio (which auto-generates `local.properties`), **or**
  - Create `D:\cloude\Notiflow\local.properties` containing `sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk` (or set `ANDROID_HOME`).

### CLI Commands

```powershell
# Run pure JVM unit tests for the suppression & group-pruning decision engine
.\gradlew.bat testDebugUnitTest

# Build the Stage 0 debug APK
.\gradlew.bat assembleDebug

# Install onto a connected physical phone or emulator
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

> **Android 13+ (API 33+) Sideload Note:** When installing a debug APK via `adb` rather than Play Store, Android greys out Notification Access under *"Restricted setting"*. In Notiflow PoC Section 1, tap **Open Notiflow App Info** -> top-right `⋮` menu -> **Allow restricted settings**, then tap **Listener Settings** and toggle **Notiflow PoC** ON.

---

## 2. Running the 6 Stage 0 Validation Experiments

| # | Milestone Question (from `Notiflow.md` §9) | How to Test in the PoC Harness | What to Observe |
| :- | :--- | :--- | :--- |
| **1** | **Source App Identification & Baseline Timing** | Select **Observe Only (Baseline)**, tap **Test A: High-Priority Alert**, and receive a message from a real app (e.g., WhatsApp / X). | Confirm `packageName`, resolved app name, `Importance`, `Sound/Vib`, and baseline `Post -> Intercept` ms appear in Section 5. |
| **2** | **Immediate Dismissal & Audio/Heads-Up Leak** | Select **Option A1: Immediate Cancel**, turn ON **3-second delay**, tap **Test A**, and immediately press **Home** or **lock the phone**. Repeat with a real muted app in Section 4. | Check `Post -> Removed` ms (`LISTENER_CANCEL`) and note whether any brief chime, vibration, or heads-up banner leaked before cancellation. |
| **3** | **OS Snooze & Automatic Resume (`snoozeNotification`)** | Select **Option A2: OS Snooze & Auto-Resume** (`15s` chip) and tap **Test A**. Wait 15 seconds (remember to toggle off self-interception before the 15s expires if you want it to stay visible upon re-post!). | Confirm `OS_SNOOZED` removal reason, verify Android automatically re-posts the notification after 15s, and check if re-posting replays audio. |
| **4** | **Grouped / Bundled Notifications** | Compare **Smart Prune Orphan Summaries** vs. **Skip Group Summaries** using **Test B: Grouped Burst (3 Msgs + Summary)** and real WhatsApp/Gmail bursts. | Confirm `Smart Prune` leaves zero empty "ghost" summary headers (`Pruned 1 orphan summary` in log), whereas `Skip` leaves an empty header. |
| **5** | **Ongoing & Foreground-Service Notifications** | Tap **Test C: Ongoing** and **Test D: 15s Foreground Svc** first with **Experimental Ongoing Cancel = OFF**, then **ON**. | Verify default mode safely skips them (`SKIP_ONGOING`), and observe whether your Android version/OEM ignores `cancelNotification` (`OS Removed: pending / retained`) when experimental cancel is forced. |
| **6** | **Hybrid DND Companion (Option C)** | Grant **DND Policy Access**, select **Option C: Hybrid Cancel + DND**, enable **3-second delay**, and run **Test A** + real muted/unmuted app messages. | Verify Option C eliminates any post-delivery sound/heads-up race leak, while checking how DND category filtering affects *unmuted* messaging apps. |

---

## 3. Completing the Stage 0 Decision Gate

Once you run the tests above on your target phone/emulator:
1. Scroll to **Section 5 (Live Interception Log)** and tap **Copy Report**.
2. Paste the Markdown diagnostic report back into chat so we can lock in **Option A1 (Cancel)**, **Option A2 (Snooze)**, or **Option C (Hybrid Cancel + DND)** and proceed to **Stage 1 (Room DB, Overnight/Recurring Rule Engine, and Production Scheduling UI)**.
