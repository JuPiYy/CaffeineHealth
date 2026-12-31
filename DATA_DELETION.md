# Delete your Caffeine Health data

**App:** Caffeine Health · **Developer:** Health. · **Contact:** healthdot.support@gmail.com

Caffeine Health works locally without an account or server. Your data is stored on your phone, in
backup files you export, in your own Google Drive if you turn that on, and on a self-hosted sync
server if you explicitly configure one. You can delete the app's local data and the sync account
yourself; exports, Drive copies, server backups and purchase records can have separate retention
rules as described below.

## How to delete your data

### 1. Data on your phone (drink history, custom drinks, health profile, settings)

- **Delete everything:** open your phone's **Settings → Apps → Caffeine Health → Storage → Clear
  storage**, **or** uninstall the app. Either removes everything the app stored on the phone.
- **Delete single entries:** on Home, swipe a drink to the left and tap **Delete**.

Deleted immediately from the phone. The developer never had a copy. Backup files you exported and
copies on a sync server are separate: delete them as described below.

### 2. Multi-device sync server (only if you configured it)

- In the app, open **Settings → My data → Sync → Delete account & sync data** and confirm. This
  calls `DELETE /v1/account` and permanently deletes the server account, all bearer tokens and all
  synced records, including deletion markers (tombstones).
- Your local phone data stays on the device. Logging out or uninstalling the app does **not** delete
  the server account or its data.
- If the server operator keeps backups or logs, contact that operator to have those copies removed;
  their retention period is separate. The app developer does not gain access to your self-hosted
  server merely because you use the sync code.

### 3. Google Drive backup (Google Play edition, only if you turned it on)

- In the app: **Settings → My data → Delete backup from Google Drive**. This also stops automatic
  backups.
- Or in Google Drive on the web: **Settings → Manage apps → Caffeine Health → Delete hidden app
  data**. To remove the app's access as well, open your Google Account → **Security → Third-party
  apps with account access → Caffeine Health → Remove access**.

Deleted immediately from your Drive. The developer cannot access this backup.

### 4. Health Connect (only if you turned it on)

Drinks the app wrote to Health Connect stay there until you delete them: open **Health Connect →
App permissions / Data → Caffeine Health** and delete its data, then revoke its permissions.

### 5. Purchase records (Google Play edition)

Your subscription or Lifetime purchase is verified by RevenueCat with a random, anonymous ID (no
name or email). The Google Play edition also checks purchase status with RevenueCat when the app
opens, so this ID exists even if you never bought Plus; you can ask for its records to be deleted
the same way. To have these purchase records deleted, email **healthdot.support@gmail.com** with the subject
"Delete my purchase data" and, if you can, the date and plan you bought. They are deleted within
30 days.

Deleting purchase records does not cancel a subscription; cancel it in Google Play first
(**Play Store → Profile → Payments & subscriptions → Subscriptions**). Google keeps its own order
and payment records as required by law, under the
[Google Privacy Policy](https://policies.google.com/privacy).

## What is kept

| Data | After you delete |
|---|---|
| Drink history, custom drinks, health profile, settings (phone) | Nothing kept on the phone; separate export/sync copies may remain |
| Backup files you exported | Kept wherever you saved them until you delete them |
| Sync account and records | Deleted by **Delete account & sync data**; operator backups/logs may remain |
| Google Drive backup | Nothing kept |
| Health Connect entries | Kept in Health Connect until you delete them there |
| RevenueCat purchase records | Deleted within 30 days of your email request |
| Google Play order and payment records | Kept by Google under its legal obligations |

More detail: [Caffeine Health privacy policy](PRIVACY.md).
