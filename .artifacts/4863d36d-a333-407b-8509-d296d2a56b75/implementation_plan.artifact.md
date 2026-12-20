# Fix Repeated Kiwix Catalog Curation & Loading Behavior

## Problem Description
When opening the Download Center, the app displays "Curating list, please wait" and "Loading curated library…". Leaving the Download Center and reopening it (without restarting the app) triggers the curation and network HEAD-check process all over again because state is held exclusively in transient `DownloadCenterActivity` instance variables (`curatedLoaded`, `curatedResolved`), which are lost when the activity is destroyed.

## Investigation Findings

1. **Execution Path**:
   - `DownloadCenterActivity.onResume()` / mode selection calls `loadCuratedCatalog(forceRefresh = false)`.
   - `loadCuratedCatalog` checks activity-scoped `curatedLoaded`. Since `DownloadCenterActivity` is recreated on navigation, `curatedLoaded` is `false`.
   - It sets `kiwixCuratedLoading = true` and launches `curatedJob` via `lifecycleScope.launch`.
   - `curatedJob` fetches collection folder indexes (`KiwixCatalog.httpGet`) and executes network `KiwixCatalog.headCheck(url)` and `KiwixCatalog.headCheck("$url.sha256")` for every single ZIM entry in `CuratedZimCatalog.zimEntries`.

2. **Root Cause**:
   - Completed curated catalog results are stored solely in `DownloadCenterActivity` instance fields rather than an application-scoped repository or singleton cache.
   - Leaving and reopening Download Center destroys the activity, discarding resolved entries and forcing a full re-curation and network pass.

## Proposed Changes

### [CuratedCatalogRepository / Caching]
#### [NEW] [CuratedCatalogRepository.kt](file:///C:/Users/3DnC3/AndroidStudioProjects/ArkMobile/app/src/main/java/com/example/arkmobile/library/CuratedCatalogRepository.kt)
- Create a singleton repository (`CuratedCatalogRepository`) that caches completed `ResolvedCurated` results in memory (and optionally persists them if appropriate).
- Provides methods to get cached results immediately without blocking or re-running network checks unless `forceRefresh = true`.
- Ensures thread-safe execution so multiple concurrent calls do not launch duplicate curation/HEAD jobs.

### [DownloadCenterActivity]
#### [MODIFY] [DownloadCenterActivity.kt](file:///C:/Users/3DnC3/AndroidStudioProjects/ArkMobile/app/src/main/java/com/example/arkmobile/library/DownloadCenterActivity.kt)
- Update `loadCuratedCatalog()` to query `CuratedCatalogRepository`.
- Display cached curated results immediately on screen without showing loading banners if resolved results are already available.
- Trigger background refresh only when explicitly requested (`forceRefresh = true` via refresh button) or when cache is empty.

## Verification Plan

### Automated Tests
- Run existing unit tests (`CuratedZimCatalogTest.kt`, `KiwixCatalogTest.kt`, etc.) via Gradle:
  `./gradlew app:testDebugUnitTest`

### Manual Verification
1. Open Download Center for the first time and verify initial curation runs.
2. Leave Download Center (return to home) and reopen Download Center without closing the app.
3. Verify that previously curated results appear instantly without showing "Curating list, please wait" or repeating network curation.
4. Tap the refresh catalog button and verify that a catalog refresh works correctly.
