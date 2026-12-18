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
const modeTabs = document.querySelectorAll(".mode-tab");
const modeContestPanel = document.getElementById("modeContestPanel");
const modeDatePanel = document.getElementById("modeDatePanel");
const modeRangePanel = document.getElementById("modeRangePanel");

const contestDateInput = document.getElementById("contestDate");
const findContestsBtn = document.getElementById("findContestsBtn");
const contestSelectWrap = document.getElementById("contestSelectWrap");
const contestSelect = document.getElementById("contestSelect");
const fetchContestBtn = document.getElementById("fetchContestBtn");
const singleDateInput = document.getElementById("singleDate");
const fetchSingleDateBtn = document.getElementById("fetchSingleDateBtn");
const rangeStartDateInput = document.getElementById("rangeStartDate");
const rangeEndDateInput = document.getElementById("rangeEndDate");
const fetchRangeBtn = document.getElementById("fetchRangeBtn");

const leetcodeSection = document.getElementById("leetcodeSection");
const lcContestDateInput = document.getElementById("lcContestDate");
const lcFindContestsBtn = document.getElementById("lcFindContestsBtn");
const lcContestSelectWrap = document.getElementById("lcContestSelectWrap");
const lcContestSelect = document.getElementById("lcContestSelect");
const lcFetchContestBtn = document.getElementById("lcFetchContestBtn");

let currentJobId = null;
let currentFilename = "";

const cfPanel = {
  platform: "Codeforces",
  handleLabel: "Codeforces Handle",
  errorBox: document.getElementById("contestErrorBox"),
  progressWrap: document.getElementById("progressWrap"),
  progressLabel: document.getElementById("progressLabel"),
  progressPercent: document.getElementById("progressPercent"),
  progressBar: document.getElementById("progressBar"),
  progressDetail: document.getElementById("progressDetail"),
  resultsWrap: document.getElementById("contestResultsWrap"),
  summaryPills: document.getElementById("contestSummaryPills"),
  resultsHead: document.getElementById("contestResultsHead"),
  resultsBody: document.getElementById("contestResultsBody"),
  downloadBtn: document.getElementById("downloadUpdatedBtn"),
  downloadSuccessBox: document.getElementById("downloadSuccessBox"),
  actionButtons: [findContestsBtn, fetchContestBtn, fetchSingleDateBtn, fetchRangeBtn],
  taskId: null,
  pollTimerId: null,
};

const lcPanel = {
  platform: "LeetCode",
  handleLabel: "LeetCode Username",
  errorBox: document.getElementById("lcErrorBox"),
  progressWrap: document.getElementById("lcProgressWrap"),
  progressLabel: document.getElementById("lcProgressLabel"),
  progressPercent: document.getElementById("lcProgressPercent"),
  progressBar: document.getElementById("lcProgressBar"),
  progressDetail: document.getElementById("lcProgressDetail"),
  resultsWrap: document.getElementById("lcResultsWrap"),
  summaryPills: document.getElementById("lcSummaryPills"),
  resultsHead: document.getElementById("lcResultsHead"),
  resultsBody: document.getElementById("lcResultsBody"),
  downloadBtn: document.getElementById("lcDownloadUpdatedBtn"),
  downloadSuccessBox: document.getElementById("lcDownloadSuccessBox"),
  actionButtons: [lcFindContestsBtn, lcFetchContestBtn],
  taskId: null,
  pollTimerId: null,
};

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

function stopPanelPolling(panel) {
  if (panel.pollTimerId !== null) {
    clearTimeout(panel.pollTimerId);
    panel.pollTimerId = null;
  }
}

function setPanelButtonsDisabled(panel, disabled) {
  panel.actionButtons.forEach((btn) => {
    btn.disabled = disabled;
  });
}

function switchCfMode(mode) {
  modeTabs.forEach((tab) => {
    tab.classList.toggle("active", tab.dataset.mode === mode);
  });
  modeContestPanel.classList.toggle("hidden", mode !== "CONTEST");
  modeDatePanel.classList.toggle("hidden", mode !== "DATE");
  modeRangePanel.classList.toggle("hidden", mode !== "RANGE");
  hideError(cfPanel.errorBox);
}

function resetPanel(panel, selectWrap, selectEl) {
  stopPanelPolling(panel);
  panel.taskId = null;
  hideError(panel.errorBox);
  hideError(panel.downloadSuccessBox);
  selectWrap.classList.add("hidden");
  selectEl.innerHTML = "";
  panel.progressWrap.classList.add("hidden");
  panel.resultsWrap.classList.add("hidden");
  panel.resultsHead.innerHTML = "";
  panel.resultsBody.innerHTML = "";
  panel.summaryPills.innerHTML = "";
  setPanelButtonsDisabled(panel, false);
  panel.downloadBtn.disabled = false;
  panel.downloadBtn.textContent = "Download Updated .xlsx";
}

function resetAllPanels() {
  switchCfMode("CONTEST");
  resetPanel(cfPanel, contestSelectWrap, contestSelect);
  resetPanel(lcPanel, lcContestSelectWrap, lcContestSelect);
}

async function deleteCurrentJob() {
  stopPanelPolling(cfPanel);
  stopPanelPolling(lcPanel);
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
  currentFilename = data.filename || "";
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

  resetAllPanels();
  contestSection.classList.toggle("hidden", !data.selectedPlatforms.includes("Codeforces"));
  leetcodeSection.classList.toggle("hidden", !data.selectedPlatforms.includes("LeetCode"));
}

function renderTaskResults(panel, task) {
  const results = task.results || [];
  const isContest = task.featureType === "CONTEST";
  const errorCount = results.filter((r) => r.problemsSolved === "Error").length;

  if (isContest) {
    const yesCount = results.filter((r) => r.attended === "Yes").length;
    const noCount = results.filter((r) => r.attended === "No").length;
    const incCount = results.filter((r) => r.attended === "Incomplete" || r.problemsSolved === "Incomplete").length;
    const incPill = incCount > 0 ? `<span class="pill">Incomplete: <strong>${incCount}</strong></span>` : "";
    panel.summaryPills.innerHTML = `
      <span class="pill">Contest: <strong>${escapeHtml(task.contestName)}</strong></span>
      <span class="pill">Attended (Yes): <strong>${yesCount}</strong></span>
      <span class="pill">Not Attended (No): <strong>${noCount}</strong></span>
      ${incPill}
      <span class="pill">Errors: <strong>${errorCount}</strong></span>
    `;
    panel.resultsHead.innerHTML = `
      <tr>
        <th>#</th>
        <th>Register Number</th>
        <th>Student Name</th>
        <th>${escapeHtml(panel.handleLabel)}</th>
        <th>Attended</th>
        <th>Problems Solved</th>
        <th>Notes</th>
      </tr>
    `;
  } else {
    const validCount = results.length - errorCount;
    panel.summaryPills.innerHTML = `
      <span class="pill">Period: <strong>${escapeHtml(task.contestName)}</strong> (IST)</span>
      <span class="pill">Checked: <strong>${validCount}</strong></span>
      <span class="pill">Errors: <strong>${errorCount}</strong></span>
    `;
    panel.resultsHead.innerHTML = `
      <tr>
        <th>#</th>
        <th>Register Number</th>
        <th>Student Name</th>
        <th>${escapeHtml(panel.handleLabel)}</th>
        <th>Problems Solved</th>
        <th>Notes</th>
      </tr>
    `;
  }

  panel.resultsBody.innerHTML = results
    .map((row, index) => {
      const isErr = row.problemsSolved === "Error" || row.attended === "Error";
      const rowClass = isErr ? "row-error" : "";

      let attendedCell = "";
      if (isContest) {
        let badgeClass = "badge-muted";
        if (row.attended === "Yes") {
          badgeClass = "badge-ok";
        } else if (row.attended === "Incomplete") {
          badgeClass = "badge-warn";
        } else if (row.attended === "Error") {
          badgeClass = "badge-error";
        }
        attendedCell = `<td><span class="badge ${badgeClass}">${escapeHtml(row.attended)}</span></td>`;
      }

      let solvedCell = `<strong>${escapeHtml(row.problemsSolved)}</strong>`;
      if (row.problemsSolved === "Error") {
        solvedCell = `<span class="badge badge-error">Error</span>`;
      } else if (row.problemsSolved === "Incomplete") {
        solvedCell = `<span class="badge badge-warn">Incomplete</span>`;
      }

      return `
        <tr class="${rowClass}">
          <td>${index + 1}</td>
          <td><code>${escapeHtml(row.registerNumber)}</code></td>
          <td>${escapeHtml(row.studentName)}</td>
          <td>${row.handle ? escapeHtml(row.handle) : '<span class="badge badge-error">Blank</span>'}</td>
          ${attendedCell}
          <td>${solvedCell}</td>
          <td>${escapeHtml(row.note || "")}</td>
        </tr>
      `;
    })
    .join("");

  panel.resultsWrap.classList.remove("hidden");
}

async function pollTaskProgress(panel, taskId) {
  try {
    const response = await fetch(`/api/progress/${encodeURIComponent(taskId)}`);
    const task = await response.json();

    if (!response.ok) {
      showError(panel.errorBox, "Progress Error", task.error || "Could not check progress.");
      setPanelButtonsDisabled(panel, false);
      return;
    }

    const total = task.total || 0;
    const completed = task.completed || 0;
    const pct = total > 0 ? Math.round((completed / total) * 100) : 100;

    panel.progressBar.style.width = `${pct}%`;
    panel.progressPercent.textContent = `${pct}%`;

    if (task.status === "QUEUED") {
      panel.progressLabel.textContent = "Queued (waiting for previous job)...";
      panel.progressDetail.textContent = `${completed} / ${total} students processed`;
    } else if (task.status === "RUNNING") {
      panel.progressLabel.textContent = `Fetching ${panel.platform} (${completed} / ${total})...`;
      panel.progressDetail.textContent = `Current: ${task.currentStudent || ""}`;
    } else if (task.status === "COMPLETED") {
      panel.taskId = task.taskId;
      panel.progressLabel.textContent = `Completed (${completed} / ${total})`;
      panel.progressDetail.textContent = "All students checked.";
      setPanelButtonsDisabled(panel, false);
      panel.downloadBtn.disabled = false;
      panel.downloadBtn.textContent = "Download Updated .xlsx";
      renderTaskResults(panel, task);
      return;
    } else if (task.status === "FAILED") {
      panel.progressLabel.textContent = "Failed";
      showError(panel.errorBox, "Fetch Error", task.errorMessage || "Task failed.");
      setPanelButtonsDisabled(panel, false);
      return;
    }

    panel.pollTimerId = setTimeout(() => pollTaskProgress(panel, taskId), 700);
  } catch {
    showError(panel.errorBox, "Network Error", "Lost connection while checking progress.");
    setPanelButtonsDisabled(panel, false);
  }
}

async function startBackgroundFetch(panel, endpointPath, payload) {
  hideError(panel.errorBox);
  hideError(panel.downloadSuccessBox);
  if (!currentJobId) {
    showError(panel.errorBox, "Session Error", "Please upload an .xlsx file first.");
    return;
  }

  stopPanelPolling(panel);
  panel.resultsWrap.classList.add("hidden");
  panel.progressWrap.classList.remove("hidden");
  panel.progressBar.style.width = "0%";
  panel.progressPercent.textContent = "0%";
  panel.progressLabel.textContent = "Starting background job...";
  panel.progressDetail.textContent = "";
  setPanelButtonsDisabled(panel, true);

  try {
    const response = await fetch(endpointPath, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });

    const data = await response.json();
    if (!response.ok) {
      panel.progressWrap.classList.add("hidden");
      setPanelButtonsDisabled(panel, false);
      showError(panel.errorBox, "Fetch Error", data.error || "Could not start background fetch.");
      return;
    }

    pollTaskProgress(panel, data.taskId);
  } catch {
    panel.progressWrap.classList.add("hidden");
    setPanelButtonsDisabled(panel, false);
    showError(panel.errorBox, "Fetch Error", "Could not start background fetch.");
  }
}

async function findContestsForPanel(panel, dateInput, findBtn, selectWrap, selectEl, apiPath, optionMapper) {
  hideError(panel.errorBox);
  selectWrap.classList.add("hidden");
  panel.resultsWrap.classList.add("hidden");

  const dateVal = dateInput.value;
  if (!dateVal) {
    showError(panel.errorBox, "Contest Lookup", "Please pick a contest date first.");
    return;
  }

  findBtn.disabled = true;
  findBtn.textContent = "Searching...";

  try {
    const response = await fetch(`${apiPath}?date=${encodeURIComponent(dateVal)}`);
    const payload = await response.json();
    if (!response.ok) {
      showError(panel.errorBox, "Contest Lookup", payload.error || "Failed to load contests.");
      return;
    }

    const contests = payload.contests || [];
    if (contests.length === 0) {
      showError(panel.errorBox, "No Contests Found", `No ${panel.platform} contests started on ${dateVal} (IST).`);
      return;
    }

    selectEl.innerHTML = contests.map(optionMapper).join("");
    selectWrap.classList.remove("hidden");
  } catch {
    showError(panel.errorBox, "Contest Lookup", "Could not contact the server.");
  } finally {
    findBtn.disabled = false;
    findBtn.textContent = "Find Contests";
  }
}

async function downloadPanelExcel(panel) {
  hideError(panel.errorBox);
  hideError(panel.downloadSuccessBox);
  if (!currentJobId || !panel.taskId) {
    showError(panel.errorBox, "Download Error", "Session already downloaded or expired. Upload the file again to run another check.");
    return;
  }

  panel.downloadBtn.disabled = true;
  panel.downloadBtn.textContent = "Preparing Download...";

  try {
    const url = `/api/jobs/${encodeURIComponent(currentJobId)}/download/${encodeURIComponent(panel.taskId)}?filename=${encodeURIComponent(currentFilename)}`;
    const response = await fetch(url);

    if (!response.ok) {
      let msg = "Download failed.";
      try {
        const err = await response.json();
        msg = err.error || msg;
      } catch {
        // Keep fallback message.
      }
      showError(panel.errorBox, "Download Error", msg);
      panel.downloadBtn.disabled = false;
      panel.downloadBtn.textContent = "Download Updated .xlsx";
      return;
    }

    const blob = await response.blob();
    const disposition = response.headers.get("Content-Disposition") || "";
    const match = disposition.match(/filename="([^"]+)"/);
    const downloadName = match ? match[1] : "cp_tracker_updated.xlsx";

    const blobUrl = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = blobUrl;
    link.download = downloadName;
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(blobUrl);

    currentJobId = null;
    cfPanel.taskId = null;
    lcPanel.taskId = null;
    panel.downloadBtn.textContent = "Downloaded & Temp File Deleted";
    panel.downloadSuccessBox.innerHTML = "<strong>Downloaded!</strong> Your temporary file has been permanently deleted from the server. Re-upload the downloaded file to append more columns.";
    panel.downloadSuccessBox.classList.remove("hidden");
  } catch {
    showError(panel.errorBox, "Download Error", "Could not download the updated Excel file.");
    panel.downloadBtn.disabled = false;
    panel.downloadBtn.textContent = "Download Updated .xlsx";
  }
}

modeTabs.forEach((tab) => {
  tab.addEventListener("click", () => switchCfMode(tab.dataset.mode));
});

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
      leetcodeSection.classList.add("hidden");
      showError(errorBox, "Upload Error", payload.error || "Upload failed.");
      return;
    }

    renderPreview(payload);
  } catch {
    previewSection.classList.add("hidden");
    contestSection.classList.add("hidden");
    leetcodeSection.classList.add("hidden");
    showError(errorBox, "Upload Error", "Could not reach the server. Make sure the Spring Boot app is running.");
  } finally {
    uploadBtn.disabled = false;
    uploadBtn.textContent = "Upload & Show Students";
  }
});

findContestsBtn.addEventListener("click", () => {
  findContestsForPanel(
    cfPanel,
    contestDateInput,
    findContestsBtn,
    contestSelectWrap,
    contestSelect,
    "/api/codeforces/contests",
    (c) => `<option value="${c.id}" data-name="${escapeHtml(c.name)}">${escapeHtml(c.name)} (${escapeHtml(c.startTimeIst)})</option>`
  );
});

fetchContestBtn.addEventListener("click", async () => {
  const selectedOption = contestSelect.options[contestSelect.selectedIndex];
  if (!selectedOption) {
    showError(cfPanel.errorBox, "Contest Error", "Please select a contest.");
    return;
  }
  await startBackgroundFetch(
    cfPanel,
    `/api/jobs/${encodeURIComponent(currentJobId)}/codeforces/contest`,
    {
      contestId: Number(selectedOption.value),
      contestName: selectedOption.dataset.name || selectedOption.textContent,
      contestDate: contestDateInput.value,
    }
  );
});

fetchSingleDateBtn.addEventListener("click", async () => {
  const dateVal = singleDateInput.value;
  if (!dateVal) {
    showError(cfPanel.errorBox, "Date Required", "Please pick an IST date.");
    return;
  }
  await startBackgroundFetch(
    cfPanel,
    `/api/jobs/${encodeURIComponent(currentJobId)}/codeforces/date-range`,
    { startDate: dateVal, endDate: dateVal }
  );
});

fetchRangeBtn.addEventListener("click", async () => {
  const startVal = rangeStartDateInput.value;
  const endVal = rangeEndDateInput.value;
  if (!startVal || !endVal) {
    showError(cfPanel.errorBox, "Dates Required", "Please pick both From and To IST dates.");
    return;
  }
  if (endVal < startVal) {
    showError(cfPanel.errorBox, "Invalid Range", "To Date cannot be earlier than From Date.");
    return;
  }
  await startBackgroundFetch(
    cfPanel,
    `/api/jobs/${encodeURIComponent(currentJobId)}/codeforces/date-range`,
    { startDate: startVal, endDate: endVal }
  );
});

lcFindContestsBtn.addEventListener("click", () => {
  findContestsForPanel(
    lcPanel,
    lcContestDateInput,
    lcFindContestsBtn,
    lcContestSelectWrap,
    lcContestSelect,
    "/api/leetcode/contests",
    (c) => `<option value="${escapeHtml(c.titleSlug)}" data-title="${escapeHtml(c.title)}" data-start="${c.startTimeSeconds}">${escapeHtml(c.title)} (${escapeHtml(c.startTimeIst)})</option>`
  );
});

lcFetchContestBtn.addEventListener("click", async () => {
  const selectedOption = lcContestSelect.options[lcContestSelect.selectedIndex];
  if (!selectedOption) {
    showError(lcPanel.errorBox, "Contest Error", "Please select a LeetCode contest.");
    return;
  }
  await startBackgroundFetch(
    lcPanel,
    `/api/jobs/${encodeURIComponent(currentJobId)}/leetcode/contest`,
    {
      titleSlug: selectedOption.value,
      contestTitle: selectedOption.dataset.title || selectedOption.textContent,
      contestDate: lcContestDateInput.value,
      startTimeSeconds: Number(selectedOption.dataset.start || 0),
    }
  );
});

cfPanel.downloadBtn.addEventListener("click", () => downloadPanelExcel(cfPanel));
lcPanel.downloadBtn.addEventListener("click", () => downloadPanelExcel(lcPanel));

clearBtn.addEventListener("click", async () => {
  await deleteCurrentJob();
  previewSection.classList.add("hidden");
  contestSection.classList.add("hidden");
  leetcodeSection.classList.add("hidden");
  resetAllPanels();
  uploadForm.reset();
  hideError(errorBox);
});
