# Authorized SURA Manager APK release — 2026-11-27

Build current main as SURA Manager 1.2.0 (versionCode 13; applicationId ir.sabagostar.suramanager), preserving the established official SURA signing identity. Include the seven-item bottom navigation, the «کاربران» page with owner names, nested taxpayer names and owner/taxpayer credit balances, and the «بانک اطلاعات» page with owner and taxpayer names and phone numbers. Do not display owner UUIDs or taxpayer IDs. Source owner contact from authenticated metadata and taxpayer details from owner-scoped synchronized profiles; do not infer or fabricate missing values.

Regenerate WebView assets and compiled manager API from sources. Run static guards, backend route and manager tests, assemble the signed Release APK, run lint, and verify package ID, version code/name, APK archive integrity, signature and certificate fingerprint. Upload APK, signature report, package metadata and SHA-256 checksum as a GitHub Actions artifact. Do not change package ID or signing credentials, publish to an app store, or grant credits. If any gate or signing prerequisite fails, report the exact failure and never substitute a debug key.


Rebuild requested after bank-directory mobile display and updated release guards.

Rebuild after latest QA correction on main.

Final rebuild trigger: includes all mobile profile lookup and directory QA changes on main.


## Authorized owner/taxpayer directory release — 2026-12-01
Build signed SURA Manager 1.2.0 / versionCode 13 from main. Regenerate WebView assets and compiled manager API from sources. Run static guards, backend route and manager directory tests, assemble signed Release APK, run lint, and verify package ID, version code/name, APK archive integrity, signature and certificate fingerprint. Upload APK, signature report, package metadata and SHA-256 checksum as a GitHub Actions artifact. Do not change package ID or signing credentials, publish to an app store, or grant credits. If any gate or signing prerequisite fails, report the exact failure and never substitute a debug key.


## Authorized seven-tab manager directory release — 2026-12-09
Build signed SURA Manager 1.2.0 / versionCode 13 from main. Regenerate WebView assets and compiled manager API from canonical sources. Verify the first two bottom tabs are «کاربران» and «بانک اطلاعات»; users view shows owner and nested taxpayer names with credit balances and never renders technical IDs; database view shows owner and taxpayer names with phone numbers. Run static guards, backend route tests, manager support/report/filter/gift/directory tests, assemble signed Release APK, lint, and verify package ID, version, APK integrity and established signing certificate. Upload APK and verification evidence as an Actions artifact. No store publication or credit changes.
