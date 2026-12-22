# Deployment Guide & Troubleshooting (Render Free Tier)

## Download Failure & "Failed to check existing Excel headers." — Root Causes & Fix

### Symptom
On the deployed Render site (512 MB RAM Free Tier), clicking **Download CodeChef .xlsx** (or **Download All Platforms .xlsx**) sometimes showed:
- `Failed to check existing Excel headers.`
- Button stayed on `Preparing...` and eventually failed with `HTTP 502` or a network error.
- Re-downloading or downloading another platform failed after the first download or after a short wait.

### Root Causes
1. **JVM Heap / Memory Limit (`502` / OOM on 512 MB Render container):**
   - `Dockerfile` previously used `-XX:MaxRAMPercentage=75.0`, allowing up to ~384 MB heap on a 512 MB container and leaving too little native/metaspace memory for Apache POI XML parsing.
   - `ExcelParserService` and `ExcelWriterService` previously opened `.xlsx` files via `Files.newInputStream(...)` + `new XSSFWorkbook(is)`, buffering the full ZIP stream in memory.
2. **Lost Temp Files After Sleep / Restart:**
   - Render Free containers spin down on idle and wipe ephemeral local storage (`temp-jobs/`). The duplicate header-check endpoint previously returned a generic error instead of a clear `410 GONE` status.
3. **Aggressive Deletion & Non-Repeatable Downloads:**
   - Older versions deleted `temp-jobs/<jobId>/` immediately upon download and had a short `15 min` TTL, so an interrupted or repeated download destroyed the workbook.
4. **Non-Tolerant Header Check & Missing Client Timeout:**
   - Any error reading a sheet header aborted the download instead of falling back to appending new columns.
   - Frontend `fetch()` calls had no timeout, so a stalled proxy could leave the button stuck on `Preparing...`.

### Fixes Applied
1. **Memory-Safe Container & POI Handling:**
   - Updated [Dockerfile](Dockerfile) to `-XX:+UseSerialGC -Xmx256m -Xms64m -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=64m`.
   - Switched `ExcelParserService` and `ExcelWriterService` to `OPCPackage.open(filePath.toFile(), PackageAccess.READ)` inside `try-with-resources`.
   - Added a `Semaphore(1)` concurrency limiter around header-check and workbook-write endpoints (returns `503` `SERVER_BUSY` calmly instead of OOMing when another Excel read/write is in flight).
   - `ExcelWriterService.writeMultipleTasksToFile` copies the uploaded file to a temp working copy, opens it **once** in `PackageAccess.READ_WRITE` mode inside `try-with-resources`, runs the duplicate-header check and cell writes in the same pass, serializes to a temp output file, closes/releases the workbook before returning, and streams the HTTP response via `StreamingResponseBody` (deleting the temp file in `finally`).
   - Added `INFO` heap logs (`heapBeforeOpen`, `heapAfterOpen`, `heapBeforeSerialize`, `heapAfterSerialize`, `heapAfterClose`) with zero student data.
2. **Structured JSON Errors & `410 GONE`:**
   - All download, header-check, and exception-handler responses now return `{ status, code, error, message, requestId }` — logged server-side with cause, with zero stack traces or student data in responses.
   - Missing temp files or tasks return `410 GONE` (`JOB_EXPIRED` / `TASK_EXPIRED`) with: `"This run expired or the server restarted. Please upload and fetch again."`
3. **Tolerant Header Check:**
   - `ExcelWriterService.findDuplicateContestsAcrossTasks` handles merged/empty header cells and falls back to returning `[]` (appending a new column set) if a sheet header cannot be read, rather than blocking downloads.
4. **Repeatable Downloads, Expiry & Manual Deletion:**
   - `tracker.job-ttl-minutes=120` (2 hours after last activity, refreshed on progress polls, header checks, and downloads).
   - Downloads never delete the temp folder; users can download repeatedly and across platforms independently, or click **Delete my data now** anytime.
5. **Client Timeouts, Retries, Safe Headers & CSV Backup:**
   - `api.js` enforces a 60-second `AbortController` timeout and retries temporary errors (`502`/`503`/`504`/network) up to 2 times.
   - Downloads send RFC 5987 safe `Content-Disposition` filenames, explicit `.xlsx` `Content-Type`, and `Cache-Control: no-store`.
   - Added delayed `URL.revokeObjectURL` (`5s`) for reliable mobile downloads.
   - Added **Export CSV backup** inside the error banner so fetched in-memory results are never wasted if the server restarted.
6. **Health Endpoint:**
   - Added `GET /health` returning `{ status, freeMemoryMb, jvmFreeMemoryMb, jvmTotalMemoryMb, jvmMaxMemoryMb, activeJobs, jobTtlMinutes }` without any student data.

### How to Verify on Live Render URL
1. **Check health:** Open `https://<your-render-url>/health` and confirm `status: "UP"`, positive `freeMemoryMb`, and `activeJobs`.
2. **Dummy 3–4 student test:**
   - Upload a small 3–4 student `.xlsx` file (Codeforces / LeetCode / CodeChef) and run a contest fetch.
   - Click **Download <Platform> .xlsx** once — confirm the `.xlsx` downloads cleanly with a safe filename and opens in Excel.
   - Click **Download <Platform> Again** immediately — confirm it succeeds a second time without deleting the job.
   - Wait 5–10 minutes and download again — confirm it still succeeds.
   - Test downloading on a mobile browser (Android Chrome / iOS Safari).
3. **Simulate server restart / expiry:**
   - Restart the service from Render Dashboard (or wait past TTL), then click **Download** on the already-open tab.
   - Confirm the UI calmly shows: `"This run expired or the server restarted. Please upload and fetch again."` along with the **Export CSV backup** button.
4. **Manual cleanup:**
   - Click **Delete my data now** and verify `/health` `activeJobs` drops back down.

### Memory Benchmark (`-XX:+UseSerialGC -Xmx256m -Xms64m`, synthetic 416.8 KB 3-sheet `.xlsx`)
- **Streaming StAX patcher (new default, `tracker.excel-writer=streaming`):** `+14.22 MB` pre-GC (`19.95 MB` total), **`5.97 MB` post-GC**, `8.2 s` — **8.7× less peak heap** than POI.
  - Copies all other ZIP entries unchanged (`xl/styles.xml` and `xl/sharedStrings.xml` SHA-256 identical).
  - Writes inline strings & numbers, reuses existing style indexes, preserves formulas & row attributes, and sets `<calcPr fullCalcOnLoad="1"/>` only when formulas or `calcChain.xml` exist.
- **POI single-pass write (`tracker.excel-writer=poi` / safe fallback):**
  - Single `XSSFWorkbook` open: `~91 MB` retained (`~101 MB` live pre-GC) — ~224× amplification from compressed XML.
  - Header check (same pass): `+0.34 MB` extra (no second open).
  - Write + serialize peak: `~129–132 MB` during `workbook.write(out)` (`11.4 s`).
  - After close & release (post-GC): `~10.1 MB`.
- **Two concurrent workbooks (old `Semaphore(2)`):** `~185 MB` retained / `~207 MB` pre-GC → near the `247.5 MB` max heap, risking OOM on 512 MB Render containers.
- **Rollback flag:** Set `TRACKER_EXCEL_WRITER=poi` (or `tracker.excel-writer=poi`) to switch back to the POI write path without code changes.
- **Limits & Cleanup (Phase C/D):**
  - Upload limit synced to `2 MB` (`spring.servlet.multipart.max-file-size=2MB`, `tracker.max-file-size-bytes=2097152`) and `200 rows/sheet` (`600` total).
  - Job TTL reduced to `30 minutes` (`tracker.job-ttl-minutes=30`), plus `PlatformQueueService.cleanupStaleTasks()` runs every 60s to cancel idle running jobs after `10 minutes` without polling and remove delivered terminal jobs after `5 minutes`.
  - Browser keeps file + preview + fetched results in `sessionStorage` only (no `IndexedDB` or `localStorage` for user data). Clicking `✕` removes file & derived state, cancels the running job, and keeps platform selection.
  - Stateless download endpoint: `POST /api/download/stateless` (`file` + `tasksJson` + `onDuplicate=ask|skip|overwrite`). Uses `StreamingXlsxPatcher` + `Semaphore(1)`, returns `409 Conflict` JSON with duplicate headers on `ask`, streams the `.xlsx`, and deletes all temp files immediately in `finally`.
