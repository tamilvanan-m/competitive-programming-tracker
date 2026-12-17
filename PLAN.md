# Competitive Programming Tracker — Project Plan (Java + Spring Boot)

## 1. Goal
Build a simple, public web application where anyone (such as college staff) can upload an `.xlsx` student list, select coding platform(s) and a check mode, fetch live results directly from the platforms, view/rank the results, and download the updated Excel file — with **no login**, **no accounts**, and **no database storing student data**.

---

## 2. Tech Stack
- **Language:** Java (JDK 25 LTS installed at `C:\Program Files\Java\jdk-25.0.3`)
- **Framework:** Spring Boot (Spring Web + Validation)
- **Build Tool:** Maven (with Maven Wrapper `mvnw.cmd` so it works without needing global `mvn` on `PATH`)
- **Excel Handling:** Apache POI (`org.apache.poi:poi-ooxml`)
- **HTTP & JSON:** Java `HttpClient` + Jackson (`ObjectMapper`, built into Spring Boot)
- **Timezone:** `java.time.ZoneId.of("Asia/Kolkata")` (IST = UTC+5:30)
- **Frontend:** Simple HTML, CSS, and vanilla JavaScript (including `fetch()` polling for the live progress bar)
- **Storage & Privacy:** No database for student data. Each upload gets an isolated temporary folder (`temp-jobs/<jobId>/`) that is deleted right after download/processing (plus automatic expiry cleanup).
- **Interview Readiness:** Every class will be kept simple, single-purpose, and clearly explained after each phase so you can explain the design in interviews.

---

## 3. Planned Simple Class Architecture
- `TrackerApplication` — Spring Boot entry point (`@SpringBootApplication`, `@EnableScheduling`).
- `config/TrackerProperties` — Central configuration values (max file size, max rows, upload rate limit, temp folder TTL).
- `model/` — Simple Java classes/records (`UnifiedStudent`, `ParseResult`, `FetchJobStatus`, `RankingRow`, etc.).
- `controller/TrackerController` — Handles web pages, `.xlsx` upload, progress polling, download, and error responses.
- `service/JobStorageService` — Creates isolated `temp-jobs/<jobId>/` folders, deletes files after download, and runs scheduled cleanup for abandoned jobs.
- `service/UploadRateLimiter` — Per-IP sliding-window rate limiter (**5 uploads/minute**; progress checks are never limited).
- `service/ExcelParserService` — Validates `.xlsx` files with Apache POI, enforces row limits, matches students across sheets by `Register Number`, and flags column/name mismatches.
- `service/ExcelWriterService` — Finds the first empty column from left to right and writes new headers + results without overwriting existing data.
- `service/PlatformQueueService` — Background `ExecutorService` job queue that processes platform fetches respecting rate limits, tracks progress (`completed / total`), and prevents HTTP timeouts.
- `service/client/CodeforcesClient`, `LeetCodeClient`, `CodeChefClient` — Platform-specific API clients returning results or `"Error"` on missing/incomplete data.
- `service/RankingService` — Combines students by `Register Number` and computes per-platform and combined scaled-to-100 rankings.

---

## 4. Input Excel Format
An `.xlsx` file containing one sheet per platform:
- Sheets: `Codeforces`, `LeetCode`, `CodeChef` (at least one selected; extra sheets like `INDEX` or `check` are ignored)
- Required columns in each sheet (on Row 1, or on Row 2 when Row 1 holds merged contest titles):
  1. `Register Number` / `REG NUMBER` (unique key used to match students across sheets)
  2. `Name` (Student Name)
  3. `Username` / `<Platform> ID` (e.g., `CODEFORCES ID`, `LEETCODE ID`, `CODECHEF  ID`)
- Summary/footer rows below the student list (such as `ATTENDED`, `NOT ATTENDED`, `TOTAL`) are ignored when reading students.
- If required columns are missing or misspelled, or if the same `Register Number` has mismatched names across sheets (or duplicates in a sheet), show a clear message to the user.

---

## 5. Core Rules & Security Limits
1. **Excel Writing Rules:**
   - Write new results into the **first empty column from left to right**.
   - Put the **date and feature name in the header** (for Contest: two side-by-side columns, e.g., `2026-12-10 Contest - Attended` and `2026-12-10 Contest - Solved`).
   - **Never overwrite** existing columns or old data.
2. **Counting, Timezone & Error Rules:**
   - Convert all submission and contest timestamps to **IST (`Asia/Kolkata`, UTC+5:30)**.
   - Count each solved problem **only once** within the selected date or date range.
   - If a username is missing, invalid, or platform data is missing/incomplete/unreachable, write **`Error`** — never `0` or `No`.
3. **Background Queue, Platform Throttling & Progress Bar:**
   - Run platform fetches in a **background job queue** (`ExecutorService`) with per-platform rate-limit delays so long runs never time out an HTTP request.
   - Show a **live progress bar** on the webpage that polls `/api/progress/{jobId}` (`completed / total`).
4. **Privacy, File Safety & Anti-Abuse Limits:**
   - **No login / no accounts / no database for student data.**
   - **Strict `.xlsx` only:** Reject `.xls`, `.csv`, `.xlsm`, or non-Excel files (validate extension + ZIP/OOXML signature + Apache POI parse, reject macro-enabled files).
   - **File size limit:** Max **2 MB** per upload (`spring.servlet.multipart.max-file-size=2MB`).
   - **Row limit:** Max **200 students** per sheet (and max **600 rows** total across selected sheets).
   - **Per-user isolation & auto-delete:** Each uploaded file is stored in an isolated `temp-jobs/<jobId>/` folder. Once the updated file is downloaded (or if abandoned after 15 minutes), that folder is permanently deleted.
   - **Upload rate limiting:** Limit repeated **uploads** to **5 per minute per IP** (progress-check polling endpoints are **not** rate-limited).

---

## 6. Build Phases (One Phase at a Time)

### Phase 1: Upload `.xlsx`, Select Platform(s), Show Students
- Initialize Maven + Spring Boot project (`pom.xml` + Maven Wrapper `mvnw.cmd`) targeting JDK 25 LTS + Apache POI.
- Build the home page (`index.html` + `style.css` + minimal JS): `.xlsx` upload form + platform checkboxes (`Codeforces`, `LeetCode`, `CodeChef`) + sample `.xlsx` download button.
- Validate `.xlsx` only, file size (`<= 2 MB`), sheet names, required columns (`Register Number`, `Name`, `Username`), and row limits (`<= 200` per sheet, `<= 600` total).
- Match students across selected sheets by **Register Number**; show clear messages if columns are missing/wrong, register numbers are duplicated, or names differ for the same register number across sheets.
- Apply the **5 uploads per minute per IP** rate limit on uploads.
- Save the uploaded file inside `temp-jobs/<jobId>/` (no database) and display the parsed student table.
- **Deliverable & Test:** Run the Spring Boot app, upload a sample `.xlsx`, verify students display cleanly, mismatched columns/names show clear warnings, and invalid/oversized/non-`.xlsx` files are rejected. Explain every class created.

### Phase 2: Codeforces Contest Attendance & Solved Count
- Fetch the Codeforces contest list and find contests on the selected IST date (let user pick the specific contest if multiple occurred on that date).
- Build `PlatformQueueService` + live progress bar (`GET /api/progress/{jobId}`, exempt from the upload rate limit) with Codeforces API rate-limit delays so long runs never time out.
- For each student on the `Codeforces` sheet:
  - `Attended`: `Yes` if they participated officially (live) during that contest, else `No`.
  - `Problems Solved`: count of unique problems solved (`OK` verdict) during the official contest window.
  - On API error, timeout, missing/blank handle, or incomplete data: record `Error` for both values (never `0` or `No`).
- Display results in a preview table on the webpage.
- **Deliverable & Test:** Pick a past Codeforces contest date, watch the progress bar, test real handles + a fake/blank handle, and verify `Yes`/`No`, solved count, and `Error` handling. Explain every new class.

### Phase 3: Write Results to Excel, Download & Auto-Delete
- Build `ExcelWriterService` using Apache POI:
  - Find the first completely empty column from left to right.
  - Write clear headers (Date + Feature) and values without touching existing columns.
- Add a **Download Updated `.xlsx`** button.
- Stream the updated `.xlsx` to the user and immediately delete `temp-jobs/<jobId>/` once the download finishes (plus `@Scheduled` cleanup for abandoned jobs older than 15 minutes).
- **Deliverable & Test:** Download the `.xlsx`, verify old columns are untouched, re-upload the downloaded file and run another check to confirm it appends to the *next* empty column, and verify `temp-jobs/` deletes the folder after download. Explain `ExcelWriterService`.

### Phase 4: Particular Date & Date Range Features (Codeforces)
- Add **Particular Date** and **Date Range** modes on the UI.
- Convert selected start/end dates to exact IST boundaries (`00:00:00` to `23:59:59` `Asia/Kolkata`).
- Fetch student submissions via the background queue, filter `OK` verdicts inside the IST window, deduplicate problems so each problem is counted **only once** in that period.
- Write results to the first empty column with headers like `2026-12-10 Solved` or `2026-12-01 to 2026-12-10 Solved`, and handle errors with `Error`.
- **Deliverable & Test:** Test single-date and multi-day ranges, duplicate accepted submissions on the same problem, and IST midnight boundary cases. Explain the updated classes.

### Phase 5: Ranking (Per Platform & Combined)
- Build `RankingService` and **Ranking** mode on the UI:
  - Rank by **Rating** or **Problems Solved** (All-time or Date Range where supported).
  - View **per-platform** rankings and **Combined** ranking.
- Match students across sheets by **Register Number**.
- **Combined Rating Formula:**
  - For each platform, find the highest rating in the uploaded group (`maxRating`).
  - Scale each student's rating: `(studentRating / maxRating) * 100` (if `No rating` / unrated / missing on that platform, count as `0`; if a fetch failed, mark clearly as `Error`).
  - Average the scaled scores across the selected platforms.
- Allow downloading the ranking table as an `.xlsx` file (and delete temp files after download).
- **Deliverable & Test:** Upload a multi-sheet file with students having ratings on some platforms and missing on others; verify scaling math and sorting. Explain `RankingService`.

### Phase 6: LeetCode, then CodeChef
- **Step 6A (Before Coding):** Explain clearly what data *can* and *cannot* reliably be fetched from LeetCode and CodeChef (public vs restricted APIs, submission history limits, contest history, rate limits) and get your confirmation.
- **Step 6B (LeetCode):** Implement `LeetCodeClient` in the background queue with IST conversion, throttling, and `Error` fallback.
- **Step 6C (CodeChef):** Implement `CodeChefClient` in the background queue with IST conversion, throttling, and `Error` fallback.
- **Deliverable & Test:** Test multi-platform uploads across Codeforces, LeetCode, and CodeChef, including combined ranking. Explain both client classes.

### Phase 7: Rate Limiting, Cleanup Hardening, Testing & Deployment
- Harden per-IP rate limiting on uploads (**5 uploads per minute per IP**, leaving progress-check polling unlimited).
- Verify all user-friendly error messages (file too large, too many rows, wrong file type, column/name mismatch, upload rate limit exceeded, expired job).
- Write thorough JUnit + Spring MockMvc tests covering concurrent isolated jobs, auto-deletion, queue progress, Excel non-overwriting, IST boundaries, and `"Error"` rules.
- Package as an executable Spring Boot JAR (`mvnw clean package`) with simple run & deployment instructions (no database or login setup needed).
- **Deliverable & Test:** Full automated test suite pass + manual end-to-end JAR run verification.

---

## 7. Approved Rules & Defaults
1. **Matching & Mismatches:** Register number is the unique key across sheets; column mismatches or name mismatches for the same register number show a clear message.
2. **Limits:** Max file size = **2 MB**, max rows = **200 students per sheet** (600 total), max **5 uploads per minute per IP** (progress checks are not limited).
3. **Queue & Progress:** Platform fetches run in a background queue respecting each platform's rate limits, with a live progress bar so long runs never time out.
4. **Contest mode:** Live official participation counts as `Attended = Yes` (not virtual/practice). If multiple contests occur on the same date, user picks one from a dropdown.
5. **Date / Date Range:** Counts all unique solved problems (both practice and contest) in that IST window.
6. **Errors & Excel Writes:** Missing/incomplete data always writes `Error` (never `0` or `No`). Results always go into the first empty column(s) from left to right and never overwrite old data.
7. **Ranking by Problems Solved:** Supports choosing between *All-time solved* or *Solved in a date range* (where supported by the platform).
