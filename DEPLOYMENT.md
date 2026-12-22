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
   - Added a `Semaphore(2)` concurrency limiter around header-check and workbook-write endpoints (returns `503` `SERVER_BUSY` calmly instead of OOMing).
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
