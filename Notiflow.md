# Notiflow -- Problem Statement & Solution Design

## 1. Problem Statement

Modern Android users receive notifications from multiple applications
throughout the day, including social media, messaging platforms,
shopping applications, games, banking applications, and work-related
tools.

However, users don't always want to receive notifications from every
application at all times.

For example:

-   A user doesn't want Twitter/X notifications between 8 PM and 8 AM.
-   A user wants Instagram notifications disabled during working hours
    (9 AM--6 PM).
-   A user wants notifications from a particular application disabled
    until a specific date and time.
-   A user wants WhatsApp notifications enabled throughout the day but
    shopping app notifications disabled during sleep hours.
-   A user wants temporary notification silence without manually
    enabling and disabling notifications every day.

Currently, Android users generally have to manually manage notification
permissions, use Do Not Disturb (DND), or configure individual
application settings. These approaches don't provide a convenient,
centralized, app-specific scheduling experience.

**The goal is to build Notiflow, an Android application that allows
users to schedule, automate, and manage notifications from installed
applications based on their preferred time windows and dates.**

The application should provide granular control over when notifications
are allowed, temporarily suppressed, or automatically restored, without
requiring users to repeatedly change individual application settings.

## 2. Proposed Solution

Notiflow will act as a centralized notification scheduling and
management system.

Users will be able to:

1.  Select any installed application.
2.  Configure notification schedules for that application.
3.  Define specific start and end times.
4.  Configure recurring schedules (daily, weekdays, weekends, custom
    days).
5.  Configure one-time notification restrictions until a specific date
    and time.
6.  Automatically restore notification availability when the scheduled
    restriction expires.
7.  Enable, disable, edit, or delete schedules at any time.
8.  Configure different schedules for different applications.

## 3. Core Functional Requirements

  -----------------------------------------------------------------------
  Feature                             Description
  ----------------------------------- -----------------------------------
  App Selection                       Display installed apps and allow
                                      individual selection.

  Time Scheduling                     Mute notifications between
                                      specified times.

  Date Scheduling                     Suppress notifications until a
                                      specific date and time.

  Recurring Rules                     Daily, weekdays, weekends, or
                                      custom days.

  Multiple Schedules                  Support multiple rules for
                                      different apps.

  Temporary Mute                      Quickly mute an app for a specified
                                      duration.

  Automatic Resume                    Automatically restore notification
                                      delivery after restrictions expire.

  Schedule Management                 Edit, pause, enable, and delete
                                      rules.

  Persistent Scheduling               Maintain schedules after app
                                      restarts and device reboots.

  Battery Efficiency                  Minimize background processing and
                                      battery consumption.
  -----------------------------------------------------------------------

## 4. Example User Scenarios

### Scenario 1: Twitter/X -- Night Mode

-   **Schedule:** 8:00 PM--8:00 AM
-   **Rule:** Suppress Twitter/X notifications every day during
    nighttime.

### Scenario 2: Instagram -- Working Hours

-   **Schedule:** 9:00 AM--6:00 PM
-   **Days:** Monday through Friday
-   **Rule:** Suppress Instagram notifications during working hours.

### Scenario 3: Shopping App -- Temporary Mute

-   **Schedule:** Until a specified date and time (for example, December
    25 at 10:00 AM)
-   **Rule:** Suppress notifications until the specified date and time.

### Scenario 4: Gaming Apps -- Weekday Focus

-   **Schedule:** 9:00 AM--5:00 PM, Monday through Friday
-   **Rule:** Prevent gaming notifications during working hours.

## 5. Non-Functional Requirements

-   **Reliability:** Schedules must survive device restarts.
-   **Performance:** Minimal CPU and memory consumption.
-   **Privacy:** No collection or transmission of notification content
    to external servers.
-   **Security:** Request only permissions necessary for the app's
    functionality.
-   **Battery:** Avoid continuously running background services where
    possible.
-   **Offline:** Core functionality should work without an internet
    connection.
-   **Compatibility:** Support modern Android versions.

## 6. Important Technical Challenge

There is an important Android platform limitation that must influence
the solution design.

Android does not generally allow third-party applications to directly
toggle notification permissions for other applications.

Notiflow should investigate two possible approaches:

  -----------------------------------------------------------------------
  Approach                How it works            Considerations
  ----------------------- ----------------------- -----------------------
  Notification Listener   Receives notification   Requires explicit
  Service                 events from other apps  notification-access
                          and can dismiss         permission. A
                          notifications according notification may
                          to schedules.           briefly appear before
                                                  the listener can
                                                  dismiss it. Dismissal
                                                  does not prevent the
                                                  source app from posting
                                                  it.

  Do Not Disturb          Uses Android's          More native, but
  integration             notification policy     generally less granular
                          access to control       for independent app
                          interruptions.          scheduling and may
                                                  affect other
                                                  notifications depending
                                                  on policy
                                                  configuration.
  -----------------------------------------------------------------------

**Important:** Neither approach should be assumed to silently prevent
another app from posting notifications in every situation. Some
notifications, foreground services, and system-level alerts have special
behavior. This must be validated across Android versions and device
manufacturers.

The product should clearly distinguish between:

-   **Suppressing or dismissing:** The notification is posted by the
    source app, then Notiflow attempts to remove it from the
    notification shade.
-   **Preventing interruption:** Android's notification policy may
    silence sounds, vibrations, or visual interruptions without
    necessarily preventing notification delivery.
-   **Preventing delivery:** This generally requires control by the
    source app or the operating system; an ordinary third-party app
    cannot universally guarantee it.

## 7. High-Level Solution Architecture

The architecture should be designed around these components:

``` mermaid
flowchart TD
    A[Notiflow Android App] --> B[Schedule Manager]
    B --> C[Schedule Database - Room]
    B --> D[Rule Evaluation Engine]
    D --> E[Notification Control Engine]
    E --> F[Notification Listener Service]
    E --> G[Do Not Disturb Integration]
    H[AlarmManager / WorkManager] --> B
    I[Device Boot Receiver] --> B
    F --> J[Android Notification System]
```

### Component Responsibilities

-   **Notiflow Android App:** UI for selecting apps and configuring
    schedules.
-   **Schedule Manager:** Creates, updates, pauses, and deletes
    scheduling rules.
-   **Room Database:** Stores app selections, rules, recurrence
    patterns, and configuration locally.
-   **Rule Evaluation Engine:** Determines whether a selected app is
    currently within a restricted time window.
-   **Notification Control Engine:** Applies the chosen suppression
    strategy.
-   **Notification Listener Service:** Observes notifications and
    applies permitted dismissal behavior.
-   **Do Not Disturb Integration:** Applies notification policy where
    the user has granted access.
-   **AlarmManager / WorkManager:** Supports time-based evaluation and
    scheduled work. Exact scheduling guarantees depend on Android
    background-execution and battery policies.
-   **Device Boot Receiver:** Re-establishes required scheduling after
    device restart.

## 8. Success Criteria

The solution will be considered successful if:

-   Users can configure notification schedules independently for
    installed apps.
-   Rules execute automatically without repeated manual intervention.
-   Recurring and one-time schedules work correctly.
-   Schedules survive device restarts.
-   The configured notification behavior resumes when restrictions
    expire.
-   Battery consumption remains minimal.
-   User data remains entirely on-device.
-   The app communicates platform limitations clearly and does not
    promise suppression behavior Android cannot guarantee.

## 9. Recommended Development Approach

  -----------------------------------------------------------------------
  Phase                               Scope
  ----------------------------------- -----------------------------------
  Phase 1 -- MVP                      App selection, notification-access
                                      onboarding, notification-listener
                                      proof of concept, recurring
                                      schedules, temporary mute, and
                                      local database.

  Phase 2 -- Advanced                 Multiple rules, custom dates,
                                      exceptions, reboot recovery,
                                      schedule conflict handling, and DND
                                      integration.

  Phase 3 -- Polish                   Statistics, notification history,
                                      widgets, quick mute, usability
                                      improvements, and battery
                                      optimization.
  -----------------------------------------------------------------------

### First Technical Milestone

Before building the complete application, implement a small proof of
concept to validate:

1.  Whether Notiflow can identify the source application for incoming
    notifications.
2.  Whether it can dismiss notifications from selected applications
    through `NotificationListenerService`.
3.  How quickly dismissal occurs after a notification is posted.
4.  What happens with grouped notifications, ongoing notifications, and
    foreground-service notifications.
5.  How behavior differs across Android versions and manufacturers.
6.  Whether DND access can provide a better experience for the intended
    use cases.

**Recommendation:** Validate notification interception and suppression
before investing heavily in the scheduling UI. This is the biggest
technical risk in Notiflow, not the scheduling engine.

## 10. Key Product Decision

The most important product decision is whether Notiflow should:

-   **Option A -- Hide notifications:** Let apps post notifications,
    then dismiss or suppress them while a schedule is active.
-   **Option B -- Silence interruptions:** Use Android's notification
    policy to reduce sounds, vibrations, and visual interruptions.
-   **Option C -- Combine both:** Use per-app notification dismissal
    where appropriate and DND integration for broader quiet periods.

These behaviors are different, and the final architecture, permission
flow, and user expectations depend on which behavior the product
promises.

For an initial MVP, validate Option A first, then evaluate whether
combining it with Option B provides a more reliable and understandable
user experience.
