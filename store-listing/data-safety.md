# Google Play Data Safety Form Answers — CodeForge

- **Does your app collect or share any of the required user data types?** No.
- **Is all of the user data collected by your app encrypted in transit?** N/A (No user data is collected or transmitted to developer servers. Optional user-initiated Git HTTPS push/pull/clone uses TLS.)
- **Do you provide a way for users to request that their data is deleted?** N/A (All project files, drafts, settings, and Keystore-encrypted Git tokens remain strictly local on the user's device and are removed when uninstalled or cleared.)
- **Analytics / Crash Reporting / Ad SDKs:** None included.
- **Permissions Rationale:**
  - `INTERNET`: Used solely for user-initiated Git clone/pull/push and loopback (`127.0.0.1`) web preview.
  - `com.termux.permission.RUN_COMMAND`: Optional user-initiated execution inside Termux.
  - `POST_NOTIFICATIONS`: Optional status notices for long-running background builds/clones.
  - `VIBRATE`: Subtle haptic feedback on Symbol Rail line crossings.
  - **Excluded Forbidden Permissions:** `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `REQUEST_INSTALL_PACKAGES`.
