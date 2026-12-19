# Competitive Programming Tracker

A stateless Java + Spring Boot web application that fetches verified contest attendance, IST solved counts, and multi-platform rankings directly from **Codeforces**, **LeetCode**, and **CodeChef** — with **no login**, **no accounts**, and **no database** storing student records.

## Key Features
- **Excel Upload & Validation (`.xlsx` only):**
  - Enforces OOXML `.xlsx` format (rejects `.csv`, `.xls`, `.xlsm` macro files, >2 MB uploads, >200 rows/sheet, >600 total rows).
  - Matches students across sheets by `Register Number` and flags missing columns or name mismatches.
- **Contest, Particular Date & Date Range (IST):**
  - **Codeforces:** Live official contest attendance (`Yes`/`No`) + unique solved count, plus Particular Date and Date Range unique problem counts in IST (`Asia/Kolkata`).
  - **LeetCode:** Contest attendance + solved count with automatic recent-submission fallback (marks `Incomplete` when cut off by LeetCode's 20-submission history cap).
  - **CodeChef:** Public profile & past-contest lookup with polite per-request delay (`2.5s` + jitter), exponential backoff (`10s`, `30s`, `60s`), `Retry-After` handling, and per-run caching (no bot-check bypasses).
- **Parallel Platform Queues & Polite Retries:**
  - Codeforces, LeetCode, and CodeChef run in parallel using separate single-thread queues and rate limiters.
  - Per-cell status classification (`SUCCESS`, `BLOCKED`, `TEMP_ERROR`, `INVALID_USER`, `INCOMPLETE`), live per-platform `Done / Blocked / Remaining` progress bars, and **Retry Failed Only (N)** for retryable failures only.
- **Ranking (Per Platform & Combined):**
  - Ranks by **Rating** (scales each platform to 100 using the group's highest rating, averages across selected platforms; unrated counts as `0`) or **Problems Solved** (All-time or Codeforces IST Date Range).
  - Marks failed entries cleanly (`Partial`, `Check username`, `Incomplete`) without counting errors as `0`, and recalculates `maxRating` after retries.
- **Non-Destructive Excel Export & Privacy:**
  - Appends results into the first empty column(s) from left to right without overwriting existing data.
  - Each upload lives in an isolated `temp-jobs/<jobId>/` directory that is deleted immediately upon download/clear (plus 15-minute TTL scheduled cleanup).
  - Per-IP sliding-window rate limit (**5 uploads/minute**; progress polling endpoints are never limited).

## Tech Stack
- **Backend:** Java 25 LTS + Spring Boot 3.5.7 + Apache POI 5.3.0 + Java `HttpClient` + Jackson
- **Frontend:** React 18, Vite, Tailwind CSS, Framer Motion, Lucide Icons (compiled into `src/main/resources/static/`)

## Build & Run Locally

### Frontend Development (Optional Hot Reload)
```powershell
npm --prefix frontend install
npm --prefix frontend run dev      # Dev server on :5173 proxying /api to :8080
npm --prefix frontend run build    # Outputs production bundle into src/main/resources/static/
```

### Run Tests
```powershell
.\mvnw.cmd clean test
```

### Build Executable JAR & Run
```powershell
.\mvnw.cmd clean package
java -jar target\cp-tracker-0.1.0.jar
```
Open `http://localhost:8080` in your browser (override the port anytime with `$env:PORT=9090` on Windows or `PORT=9090` on Linux/cloud hosts).
