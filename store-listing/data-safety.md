# Google Play Data Safety Form Answers — CodeForge

- **Does your app collect or share any of the required user data types?** No developer-side data collection. Code/prompts are sent to user-configured external endpoints **only** when the user explicitly triggers Git remote operations or opts into a Cloud AI provider after accepting the Cloud AI Privacy Consent dialog.
- **Is all of the user data collected by your app encrypted in transit?** Yes for all cloud/external transfers (HTTPS/TLS enforced for Cloud AI and Git HTTPS remotes; local `127.0.0.1` / LAN endpoints never transmit to developer servers).
- **Do you provide a way for users to request that their data is deleted?** All project files, drafts, chat history, context indexes, settings, and Keystore-encrypted tokens/keys are stored locally on the device and can be cleared directly in Settings or by uninstalling the app.
- **Analytics / Crash Reporting / Ad SDKs:** None included.
- **Permissions Rationale:**
  - `INTERNET`: Used solely for user-initiated Git clone/pull/push, user-configured AI provider requests, and loopback (`127.0.0.1`) web preview.
  - `com.termux.permission.RUN_COMMAND`: Optional user-initiated execution inside Termux.
  - `POST_NOTIFICATIONS`: Optional status notices for long-running background builds/clones.
  - `VIBRATE`: Subtle haptic feedback on Symbol Rail line crossings.
  - **Excluded Forbidden Permissions:** `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `REQUEST_INSTALL_PACKAGES`.
