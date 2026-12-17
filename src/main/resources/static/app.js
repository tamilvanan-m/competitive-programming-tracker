const uploadForm = document.getElementById("uploadForm");
const uploadBtn = document.getElementById("uploadBtn");
const excelFileInput = document.getElementById("excelFile");
const errorBox = document.getElementById("errorBox");
const previewSection = document.getElementById("previewSection");
const previewMeta = document.getElementById("previewMeta");
const summaryPills = document.getElementById("summaryPills");
const warningBox = document.getElementById("warningBox");
const tableHead = document.getElementById("tableHead");
const tableBody = document.getElementById("tableBody");
const clearBtn = document.getElementById("clearBtn");

const contestSection = document.getElementById("contestSection");
const contestErrorBox = document.getElementById("contestErrorBox");
const contestDateInput = document.getElementById("contestDate");
const findContestsBtn = document.getElementById("findContestsBtn");
const contestSelectWrap = document.getElementById("contestSelectWrap");
const contestSelect = document.getElementById("contestSelect");
const fetchContestBtn = document.getElementById("fetchContestBtn");
const progressWrap = document.getElementById("progressWrap");
const progressLabel = document.getElementById("progressLabel");
const progressPercent = document.getElementById("progressPercent");
const progressBar = document.getElementById("progressBar");
const progressDetail = document.getElementById("progressDetail");
const contestResultsWrap = document.getElementById("contestResultsWrap");
const contestSummaryPills = document.getElementById("contestSummaryPills");
const contestResultsBody = document.getElementById("contestResultsBody");

let currentJobId = null;
let pollTimerId = null;

function escapeHtml(value) {
  return String(value)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function showError(box, prefix, message) {
  box.innerHTML = `<strong>${escapeHtml(prefix)}:</strong> ${escapeHtml(message)}`;
  box.classList.remove("hidden");
}

function hideError(box) {
  box.classList.add("hidden");
  box.innerHTML = "";
}

function stopPolling() {
  if (pollTimerId !== null) {
    clearTimeout(pollTimerId);
    pollTimerId = null;
  }
}

function resetContestPanel() {
  stopPolling();
  hideError(contestErrorBox);
  contestSelectWrap.classList.add("hidden");
  contestSelect.innerHTML = "";
  progressWrap.classList.add("hidden");
  contestResultsWrap.classList.add("hidden");
  contestResultsBody.innerHTML = "";
  contestSummaryPills.innerHTML = "";
  findContestsBtn.disabled = false;
  fetchContestBtn.disabled = false;
}

async function deleteCurrentJob() {
  stopPolling();
  if (!currentJobId) {
    return;
  }
  const jobIdToDelete = currentJobId;
  currentJobId = null;
  try {
    await fetch(`/api/jobs/${encodeURIComponent(jobIdToDelete)}`, { method: "DELETE" });
  } catch {
    // Best-effort cleanup; scheduled server TTL also removes old temp folders.
  }
}

function renderPreview(data) {
  currentJobId = data.jobId;
  previewMeta.innerHTML = `File: <strong>${escapeHtml(data.filename)}</strong> &middot; Unique Students (by Register Number): <strong>${data.students.length}</strong>`;

  summaryPills.innerHTML = Object.entries(data.sheetCounts)
    .map(([platform, count]) => `<span class="pill">${escapeHtml(platform)}: <strong>${count}</strong> rows</span>`)
    .join("");

  if (data.warnings && data.warnings.length > 0) {
    const items = data.warnings.map((w) => `<li>${escapeHtml(w)}</li>`).join("");
    warningBox.innerHTML = `<strong>Warnings Found (${data.warnings.length}):</strong><ul>${items}</ul>`;
    warningBox.classList.remove("hidden");
  } else {
    warningBox.classList.add("hidden");
    warningBox.innerHTML = "";
  }

  const platformHeaders = data.selectedPlatforms
    .map((platform) => `<th>${escapeHtml(platform)} Username</th>`)
    .join("");

  tableHead.innerHTML = `
    <tr>
      <th>#</th>
      <th>Register Number</th>
      <th>Student Name</th>
      ${platformHeaders}
      <th>Notes</th>
    </tr>
  `;

  tableBody.innerHTML = data.students
    .map((student, index) => {
      const hasIssues = student.issues && student.issues.length > 0;
      const platformCells = data.selectedPlatforms
        .map((platform) => {
          if (Object.prototype.hasOwnProperty.call(student.usernames, platform)) {
            const uname = student.usernames[platform];
            return uname
              ? `<td>${escapeHtml(uname)}</td>`
              : `<td><span class="badge badge-warn">Blank (Error on fetch)</span></td>`;
          }
          return `<td><span class="badge badge-muted">Not in sheet</span></td>`;
        })
        .join("");

      const notesCell = hasIssues
        ? `<span class="badge badge-warn">${escapeHtml(student.issues.join("; "))}</span>`
        : `<span class="badge badge-ok">Ready</span>`;

      return `
        <tr class="${hasIssues ? "row-warn" : ""}">
          <td>${index + 1}</td>
          <td><code>${escapeHtml(student.registerNumber)}</code></td>
          <td>${escapeHtml(student.displayName)}</td>
          ${platformCells}
          <td>${notesCell}</td>
        </tr>
      `;
    })
    .join("");

  previewSection.classList.remove("hidden");

  resetContestPanel();
  if (data.selectedPlatforms.includes("Codeforces")) {
    contestSection.classList.remove("hidden");
  } else {
    contestSection.classList.add("hidden");
  }
}

function renderContestResults(task) {
  const results = task.results || [];
  const yesCount = results.filter((r) => r.attended === "Yes").length;
  const noCount = results.filter((r) => r.attended === "No").length;
  const errorCount = results.filter((r) => r.attended === "Error").length;

  contestSummaryPills.innerHTML = `
    <span class="pill">Contest: <strong>${escapeHtml(task.contestName)}</strong></span>
    <span class="pill">Attended (Yes): <strong>${yesCount}</strong></span>
    <span class="pill">Not Attended (No): <strong>${noCount}</strong></span>
    <span class="pill">Errors: <strong>${errorCount}</strong></span>
  `;

  contestResultsBody.innerHTML = results
    .map((row, index) => {
      let badgeClass = "badge-muted";
      let rowClass = "";
      if (row.attended === "Yes") {
        badgeClass = "badge-ok";
      } else if (row.attended === "Error") {
        badgeClass = "badge-error";
        rowClass = "row-error";
      }

      const solvedCell = row.problemsSolved === "Error"
        ? `<span class="badge badge-error">Error</span>`
        : `<strong>${escapeHtml(row.problemsSolved)}</strong>`;

      return `
        <tr class="${rowClass}">
          <td>${index + 1}</td>
          <td><code>${escapeHtml(row.registerNumber)}</code></td>
          <td>${escapeHtml(row.studentName)}</td>
          <td>${row.handle ? escapeHtml(row.handle) : '<span class="badge badge-error">Blank</span>'}</td>
          <td><span class="badge ${badgeClass}">${escapeHtml(row.attended)}</span></td>
          <td>${solvedCell}</td>
          <td>${escapeHtml(row.note || "")}</td>
        </tr>
      `;
    })
    .join("");

  contestResultsWrap.classList.remove("hidden");
}

async function pollTaskProgress(taskId) {
  try {
    const response = await fetch(`/api/progress/${encodeURIComponent(taskId)}`);
    const task = await response.json();

    if (!response.ok) {
      showError(contestErrorBox, "Progress Error", task.error || "Could not check progress.");
      fetchContestBtn.disabled = false;
      findContestsBtn.disabled = false;
      return;
    }

    const total = task.total || 0;
    const completed = task.completed || 0;
    const pct = total > 0 ? Math.round((completed / total) * 100) : 100;

    progressBar.style.width = `${pct}%`;
    progressPercent.textContent = `${pct}%`;

    if (task.status === "QUEUED") {
      progressLabel.textContent = "Queued (waiting for previous job)...";
      progressDetail.textContent = `${completed} / ${total} students processed`;
    } else if (task.status === "RUNNING") {
      progressLabel.textContent = `Fetching Codeforces (${completed} / ${total})...`;
      progressDetail.textContent = `Current: ${task.currentStudent || ""}`;
    } else if (task.status === "COMPLETED") {
      progressLabel.textContent = `Completed (${completed} / ${total})`;
      progressDetail.textContent = "All students checked.";
      fetchContestBtn.disabled = false;
      findContestsBtn.disabled = false;
      renderContestResults(task);
      return;
    } else if (task.status === "FAILED") {
      progressLabel.textContent = "Failed";
      showError(contestErrorBox, "Fetch Error", task.errorMessage || "Task failed.");
      fetchContestBtn.disabled = false;
      findContestsBtn.disabled = false;
      return;
    }

    pollTimerId = setTimeout(() => pollTaskProgress(taskId), 700);
  } catch {
    showError(contestErrorBox, "Network Error", "Lost connection while checking progress.");
    fetchContestBtn.disabled = false;
    findContestsBtn.disabled = false;
  }
}

uploadForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  hideError(errorBox);

  const selected = Array.from(uploadForm.querySelectorAll('input[name="platforms"]:checked'))
    .map((cb) => cb.value);

  if (selected.length === 0) {
    showError(errorBox, "Upload Error", "Please select at least one platform.");
    return;
  }

  const file = excelFileInput.files[0];
  if (!file) {
    showError(errorBox, "Upload Error", "Please choose an .xlsx file to upload.");
    return;
  }

  uploadBtn.disabled = true;
  uploadBtn.textContent = "Uploading...";

  try {
    await deleteCurrentJob();

    const formData = new FormData();
    formData.append("file", file);
    selected.forEach((p) => formData.append("platforms", p));

    const response = await fetch("/api/upload", {
      method: "POST",
      body: formData,
    });

    const payload = await response.json();
    if (!response.ok) {
      previewSection.classList.add("hidden");
      contestSection.classList.add("hidden");
      showError(errorBox, "Upload Error", payload.error || "Upload failed.");
      return;
    }

    renderPreview(payload);
  } catch {
    previewSection.classList.add("hidden");
    contestSection.classList.add("hidden");
    showError(errorBox, "Upload Error", "Could not reach the server. Make sure the Spring Boot app is running.");
  } finally {
    uploadBtn.disabled = false;
    uploadBtn.textContent = "Upload & Show Students";
  }
});

findContestsBtn.addEventListener("click", async () => {
  hideError(contestErrorBox);
  contestSelectWrap.classList.add("hidden");
  contestResultsWrap.classList.add("hidden");

  const dateVal = contestDateInput.value;
  if (!dateVal) {
    showError(contestErrorBox, "Contest Lookup", "Please pick a contest date first.");
    return;
  }

  findContestsBtn.disabled = true;
  findContestsBtn.textContent = "Searching...";

  try {
    const response = await fetch(`/api/codeforces/contests?date=${encodeURIComponent(dateVal)}`);
    const payload = await response.json();
    if (!response.ok) {
      showError(contestErrorBox, "Contest Lookup", payload.error || "Failed to load contests.");
      return;
    }

    const contests = payload.contests || [];
    if (contests.length === 0) {
      showError(contestErrorBox, "No Contests Found", `No Codeforces contests started on ${dateVal} (IST).`);
      return;
    }

    contestSelect.innerHTML = contests
      .map((c) => `<option value="${c.id}" data-name="${escapeHtml(c.name)}">${escapeHtml(c.name)} (${escapeHtml(c.startTimeIst)})</option>`)
      .join("");
    contestSelectWrap.classList.remove("hidden");
  } catch {
    showError(contestErrorBox, "Contest Lookup", "Could not contact the server.");
  } finally {
    findContestsBtn.disabled = false;
    findContestsBtn.textContent = "Find Contests";
  }
});

fetchContestBtn.addEventListener("click", async () => {
  hideError(contestErrorBox);
  if (!currentJobId) {
    showError(contestErrorBox, "Session Error", "Please upload an .xlsx file first.");
    return;
  }

  const selectedOption = contestSelect.options[contestSelect.selectedIndex];
  if (!selectedOption) {
    showError(contestErrorBox, "Contest Error", "Please select a contest.");
    return;
  }

  const contestId = Number(selectedOption.value);
  const contestName = selectedOption.dataset.name || selectedOption.textContent;
  const contestDate = contestDateInput.value;

  stopPolling();
  contestResultsWrap.classList.add("hidden");
  progressWrap.classList.remove("hidden");
  progressBar.style.width = "0%";
  progressPercent.textContent = "0%";
  progressLabel.textContent = "Starting background job...";
  progressDetail.textContent = "";

  fetchContestBtn.disabled = true;
  findContestsBtn.disabled = true;

  try {
    const response = await fetch(`/api/jobs/${encodeURIComponent(currentJobId)}/codeforces/contest`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ contestId, contestName, contestDate }),
    });

    const payload = await response.json();
    if (!response.ok) {
      progressWrap.classList.add("hidden");
      fetchContestBtn.disabled = false;
      findContestsBtn.disabled = false;
      showError(contestErrorBox, "Fetch Error", payload.error || "Could not start contest fetch.");
      return;
    }

    pollTaskProgress(payload.taskId);
  } catch {
    progressWrap.classList.add("hidden");
    fetchContestBtn.disabled = false;
    findContestsBtn.disabled = false;
    showError(contestErrorBox, "Fetch Error", "Could not start background fetch.");
  }
});

clearBtn.addEventListener("click", async () => {
  await deleteCurrentJob();
  previewSection.classList.add("hidden");
  contestSection.classList.add("hidden");
  resetContestPanel();
  uploadForm.reset();
  hideError(errorBox);
});
