# Authorized SURA invoice APK release — 2026-11-27

Build current main as SURA invoice 0.148.0 (versionCode 148; applicationId ir.saba.invoice), preserving the established official signing identity and upgrade compatibility. This release adds authenticated, no-OTP mobile-number entry from Account > Personal Information; after successful registration, show a reminder to enter the mobile number there. Store the number in the signed-in user's central Supabase Auth user_metadata, not only on-device.

Run JVM regression tests and lint, assemble the signed Release APK, and verify package ID, version code/name, APK archive integrity, signature and certificate fingerprint. Upload APK, signature report, package metadata and SHA-256 checksum as a GitHub Actions artifact. Do not change package ID or signing credentials, publish to a store, perform live payments, grant credits, or submit tax invoices. If any gate or signing prerequisite fails, report the exact failure and never substitute a debug key.


Rebuild requested after mobile-profile integration and regression test additions.

Rebuild after latest QA correction on main.

Final rebuild trigger: includes all mobile profile lookup and directory QA changes on main.


Rebuild requested on 2026-11-29: build the current main revision including Persian user-facing invoice submission error explanations. Preserve the existing release version, applicationId, signing identity, all regression/lint gates, APK integrity and signer verification. Upload the verified signed APK artifact; no store publication, live payments, credit grants, or tax submissions.


Rebuild requested on 2026-11-29 after successful CI: include the Persian invoice error mapping, safe retry/inquiry behavior, editable rejected invoice flow, and automatic editable payment-date synchronization from issue date. Preserve version 0.148.0, package ir.saba.invoice, signing identity, and all release verification gates. Build and upload only the verified signed APK artifact; do not publish to any store or perform live tax submissions/payments.


## Release request — owner contact and manager directory

Build SURA 0.151.0 (versionCode 151; applicationId ir.saba.invoice) with mandatory owner mobile number in account registration. Validate Iranian mobile format, persist the number in Supabase Auth user_metadata at signup, and expose it to the manager's authenticated database directory. The manager database directory must show taxpayer full name and phone alongside owner name; its API must read owner-scoped taxpayer profiles. Run registration validation, gateway payload, Compose registration tests, manager directory regression tests, JVM tests and lint. Preserve package IDs and established signing certificates; build and verify signed Release APKs only. No debug signing, store publication, payments or tax submission.