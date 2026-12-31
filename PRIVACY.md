# Caffeine Health privacy policy

**Effective date:** 29 December 2026
**Developer (data controller / data fiduciary):** Uditt Chauhan, publishing as "Health.", India
**Contact and grievances:** healthdot.support@gmail.com

Caffeine Health is a caffeine tracker for Android. It works without an account, and your health
information stays on your device by default. Optional features such as a backup or the opt-in
self-hosted multi-device sync can move copies to a service or server you choose. This policy explains
what the app stores, when data leaves your device, and the choices you have.

It covers both editions:

- **The open-source edition** (GitHub, F-Droid, IzzyOnDroid), which has no purchases.
- **The Google Play edition**, which adds optional Google Drive backup and the optional
  Caffeine Health+ purchase. The extra data handling for purchases is described under
  "Purchases" below.

## The short version

- Local use needs no account and no server. Your drink history and health profile stay on your
  device unless you choose a backup or the optional self-hosted multi-device sync. Signing in with
  Google is only used for the optional Google Drive backup; sync uses the account on the server URL
  you enter yourself.
- No advertising, no advertising ID, no analytics or tracking SDKs, and no selling of data.
- Data leaves your device in these cases: a barcode lookup, Health Connect, a backup you make,
  Google Drive backup (Google Play edition), optional multi-device sync to a server you configure,
  Android's own device backup, and, in the Google Play edition only, the purchase check described
  under "Purchases". That check runs when the app opens, even if you never buy anything, and it
  never includes health data.

## Information stored on your device

By default, the app stores the following in its private app storage. If you enable a backup or sync,
copies can also leave the device as described below:

- **Drink history:** drinks you log, amounts, caffeine content, times and durations.
- **Custom drinks:** names, caffeine values and any photo you choose for them.
- **Caffeine and sleep profile (optional answers):** age range, body weight, insomnia, smoking,
  alcohol and caffeine habits, liver condition, medications that affect caffeine, CYP1A2/AHR
  genotype, and hormonal status, including pregnancy trimester or hormonal contraceptives.
  These answers are used to estimate how quickly your body clears caffeine and are included in
  backups or sync only when you enable those features.
- **Sleep settings:** bedtime, weekly sleep schedule and sleep threshold.
- **App settings:** reminders, appearance, language, date and time preferences and similar.

Every profile question is optional. Using a self-hosted sync server does not itself give the app
developer a copy of or access to this information; the operator of the server you choose can
technically read the data sent to that server.

## When data leaves your device

### Barcode lookup (Open Food Facts)

When you scan a product barcode, the camera image is decoded **on your device** and is never stored
or sent. If you agree to look the product up, the app sends **only the barcode number** to
[Open Food Facts](https://world.openfoodfacts.org), a free, open product database. Like any web
request, this exposes your IP address and an app identifier (the app name and version) to Open
Food Facts. No drink history or profile data is sent. Open Food Facts handles this request under its
own [privacy policy](https://world.openfoodfacts.org/privacy).

### Health Connect (optional)

If you turn it on, Caffeine Health uses Android Health Connect to:

- **write** the caffeine (nutrition) and hydration of drinks you log;
- **read** nutrition records, so caffeine logged by other apps can appear in your history;
- **read** sleep sessions, to adjust your bedtime estimate.

You grant and revoke each permission in Android's Health Connect settings. Data read from Health
Connect is used only for these features. It stays on your device, except that caffeine records
imported into your history are included in backups you create or turn on (a manual export and
your own Google Drive backup). It is never sent to the developer, never used for advertising and
never sold.

The use of information received from Health Connect adheres to the
[Health Connect Permissions policy](https://support.google.com/googleplay/android-developer/answer/12991134),
including the Limited Use requirements.

### Backups you create

**My data → Export** writes a backup file (drink history, custom drinks, profile and settings) to a
location **you** choose. What happens to that file afterwards, for example if you save it to a
cloud drive, is up to you and the service you pick.

### Multi-device sync (optional, both editions)

If you explicitly register or log in under **My data → Sync** and enter a server URL, the app sends
your manually logged drink history, custom drinks with their serving units, and the syncable profile
and app settings to that server. It transfers complete record snapshots when you tap **Sync now**
and, if automatic sync is enabled, about every six hours on an unmetered network. This is not a
real-time connection. Non-local server URLs must use HTTPS; plain HTTP is only accepted for local
development.

Health Connect imports, the bundled drink catalog, Health Connect and automation grants, notification
and onboarding state, Google Drive and purchase state, and the sync token/device ID stay on the
device. Sync credentials and configuration are excluded from Android backup. A sync never grants
Health Connect, automation, notification or other permissions on another device.

The server receives your account email and authentication credentials and stores the email, a salted
PBKDF2 password hash, hashed bearer tokens, and the synced record payloads and version metadata.
Deletion markers (tombstones) are retained until you delete the sync account. Like any HTTPS service,
the server operator can also receive technical connection data such as your IP address.

**There is no end-to-end encryption.** Transport TLS protects the connection, but the operator of the
server you configure can technically read your drink history, profile and settings. Only use a server
you trust and whose retention, backup and security practices you accept. Providing the self-hosted
server code does not itself give the app developer access to your server or its data.

**Logout** stops the app from using that account but does not delete server data. **Delete account &
sync data** permanently deletes the server account, tokens and all synced records, including
tombstones; your local app data stays on the device. Backups made by the server operator can have a
separate retention period, so contact that operator if you also need those copies removed. The first
sync version uses full snapshots with documented size limits rather than incremental sync; see the
server README for those limits and operational requirements.

### Google Drive backup (Google Play edition, optional)

If you turn on **My data → Google Drive backup**, or choose **Restore from Google Drive** during
setup, you sign in with Google and allow the app to use a private app-data folder in **your own**
Google Drive. The app can see only the files it creates there, not the rest of your Drive.

- **What is stored:** the same backup file as a manual export: drink history, custom drinks, your
  caffeine and sleep profile answers, and settings. It is uploaded once a day while backup is on,
  and when you tap **Back up now**. Only the newest copy is kept.
- **Who can access it:** you, through the app. The file sits in your Google account under
  [Google's Privacy Policy](https://policies.google.com/privacy). The developer has no copy, no
  server and no access to it.
- **Control:** turn backup off at any time; **Delete backup from Google Drive** removes the copy.
  You can also delete it in Google Drive (Settings → Manage apps → Caffeine Health → Delete hidden
  app data) and revoke access in your Google Account's third-party connections.

Caffeine Health's use and transfer of information received from Google APIs adheres to the
[Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy),
including the Limited Use requirements. That information is used only to store and restore your
own backup, is never used for advertising, and is never sold or shared.

### Android device backup

If Android backup is enabled on your phone, Android may include the app's **settings file** in your
Google account backup and in device-to-device transfers. That file contains your preferences **and
your caffeine and sleep profile answers**. Your drink history and purchase state are excluded.
Google handles this backup under its own terms. You can turn it off in your phone's backup settings.

### Fonts

The app may request its typeface (Montserrat) through the font service in Google Play services on
your device. No personal data is included in that request.

### Automation and widgets

Automation lets apps you set up (for example Tasker or MacroDroid) log drinks by sending a command
to Caffeine Health. While automation is turned on, any app on your phone can send that command, so
turn it off if you don't use it. Home-screen widgets show your current caffeine level. Both work
locally and send nothing to the developer.

### Notifications

Reminders are scheduled and shown on your device. No notification service or server is involved.

## Purchases (Google Play edition only)

Caffeine Health+ is an optional purchase. Everything in the free app keeps working without it.
Until Plus is on sale in your Google Play country, its features are free there.

The Google Play edition checks your purchase status each time the app opens, including when you
have never bought anything and when Plus is not on sale in your country. That check is the only
reason the services below receive data when you have not made a purchase.

- **Google Play** processes the payment. Google receives your payment details and Google account
  under the [Google Privacy Policy](https://policies.google.com/privacy). The developer never
  sees your card or payment details.
- **RevenueCat** (RevenueCat, Inc., United States) verifies purchases on the developer's behalf.
  To do this it receives a **random, anonymous app user ID** created by the app (not your name,
  email or Google account), your purchase records from Google Play (product, purchase and renewal
  dates, transaction identifiers, price and currency, country), the app version, basic device and
  operating-system information, and your IP address. Collection of device identifiers such as
  the advertising ID is turned off. RevenueCat handles this data under its
  [privacy policy](https://www.revenuecat.com/privacy).
- **Google Play Billing** is part of Google Play services. Google may receive technical
  information about the billing connection, such as device and app details, under the
  [Google Privacy Policy](https://policies.google.com/privacy).
- **No health data is shared for purchases.** Your drink history, health profile and sleep data
  are never sent to Google Play Billing or RevenueCat.
- The app keeps a small local record of your purchase status and your one free trial day. It is
  stored privately, is not included in backups, and is removed when you uninstall the app.
- **Restore purchases** restores access only. It does not restore drink history, which is stored
  outside your device only in backups you create or on a sync server you explicitly configure.

Purchase data is processed to provide and verify what you bought. RevenueCat and Google may store
it outside your country, including in the United States.

## Sharing and disclosure

The developer does not sell, rent or trade personal data, and does not share it for advertising.
Apart from the services named above, which you use by choosing the related feature, data is only
disclosed when required by law or valid legal process, or when necessary to protect the rights,
safety or security of users or others. The developer does not receive your drink history, health
profile or sync account merely because you use the optional self-hosted sync. Outside your device,
copying can occur through the anonymous purchase records described above, your own Google Drive
backup, exports you save elsewhere, and the sync server you choose; the operators of those services
have the access described in their respective sections.

## Permissions

| Permission | Why |
|---|---|
| Camera | Scanning barcodes, decoded on your device |
| Internet | Barcode lookups, optional multi-device sync (both editions), purchases and Google Drive backup (Google Play edition) |
| Notifications | Reminders you set up |
| Run at startup | Re-scheduling your reminders after the phone restarts |
| Health Connect (nutrition, hydration, sleep) | The optional Health Connect features above |

## Retention and deletion

- Data on your device stays until you delete it. You can delete individual drinks, clear all of
  the app's data in Android (Settings → Apps → Caffeine Health → Storage → Clear storage), or
  uninstall the app; either removes everything the app stored.
- The Google Drive backup can be deleted in the app (**My data → Delete backup from Google
  Drive**) or in Google Drive. Step-by-step instructions: [Delete your data](https://ritzy-apricot-3b1.notion.site/Caffeine-Health-Delete-your-data-40c80f6db08e8088b54ed6362f8887f9).
- Sync data remains on the configured server until you use **My data → Sync → Delete account &
  sync data** or the server operator deletes it. Logout alone does not delete it. Server backups
  are subject to the operator's own retention process.
- Revoke Health Connect access at any time in Health Connect settings. Data the app already wrote
  to Health Connect can be deleted there.
- For Plus purchases, the anonymous purchase records held by RevenueCat can be deleted on request:
  email healthdot.support@gmail.com. Include the app's anonymous ID if you can; otherwise describe the purchase.
  Google keeps its own order records under its policy.

## Your rights

Depending on where you live (for example under the EU/UK GDPR or India's Digital Personal Data
Protection Act, 2023), you may have rights to access, correct, delete or port your personal data,
to withdraw consent, and to complain to a data protection authority. Because the developer holds no
account or health data about you on systems it operates, most of these rights are exercised directly
in the app. For data on a sync server you configured, contact that server's operator; for purchase
records and grievances concerning the developer, contact healthdot.support@gmail.com. The developer
aims to respond within 30 days.

## Children

Caffeine Health is intended for adults aged 18 and over and is not directed at children. The developer does not
knowingly collect personal data from children. If you believe a child has made a purchase or
otherwise provided personal data through the app, contact healthdot.support@gmail.com so it can be removed.

## Security

Data is kept in the app's private storage, which other apps cannot read. Non-local network requests
require HTTPS; plain HTTP is only accepted for loopback development. Sync bearer tokens are encrypted
with an Android Keystore key and excluded from device backup. Sync uses transport encryption only,
not end-to-end encryption, so the chosen server operator can read the payloads. Exported backup files
are not encrypted, so store them somewhere you trust. No method of storage or transmission is
completely secure, but keeping data on your device by default keeps the amount at risk small.

## Not medical advice

Caffeine estimates, sleep forecasts and Coach suggestions are estimates for healthy adults. They
are informational and are not medical advice. Commonly cited limits are about 400 mg of caffeine a
day for healthy adults and 200 mg a day during pregnancy. If you are pregnant, breastfeeding,
taking medication or have a heart, liver or anxiety condition, ask a clinician before relying on
the app.

## Changes to this policy

If this policy changes, the new version will be published at this address with a new effective
date, and significant changes will be noted in the app's release notes.

## Contact

Uditt Chauhan ("Health.") · healthdot.support@gmail.com
