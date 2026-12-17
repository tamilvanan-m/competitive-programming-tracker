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

let currentJobId = null;

function escapeHtml(value) {
  return String(value)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function showError(message) {
  errorBox.innerHTML = `<strong>Upload Error:</strong> ${escapeHtml(message)}`;
  errorBox.classList.remove("hidden");
}

function hideError() {
  errorBox.classList.add("hidden");
  errorBox.innerHTML = "";
}

async function deleteCurrentJob() {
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
}

uploadForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  hideError();

  const selected = Array.from(uploadForm.querySelectorAll('input[name="platforms"]:checked'))
    .map((cb) => cb.value);

  if (selected.length === 0) {
    showError("Please select at least one platform.");
    return;
  }

  const file = excelFileInput.files[0];
  if (!file) {
    showError("Please choose an .xlsx file to upload.");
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
      showError(payload.error || "Upload failed.");
      return;
    }

    renderPreview(payload);
  } catch {
    previewSection.classList.add("hidden");
    showError("Could not reach the server. Make sure the Spring Boot app is running.");
  } finally {
    uploadBtn.disabled = false;
    uploadBtn.textContent = "Upload & Show Students";
  }
});

clearBtn.addEventListener("click", async () => {
  await deleteCurrentJob();
  previewSection.classList.add("hidden");
  uploadForm.reset();
  hideError();
});
