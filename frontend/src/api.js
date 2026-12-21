export function uploadWorkbook(file, selectedPlatforms, { onProgress } = {}) {
  const formData = new FormData();
  formData.append("file", file);
  selectedPlatforms.forEach((p) => formData.append("platforms", p));

  if (typeof onProgress !== "function" || typeof XMLHttpRequest === "undefined") {
    return fetch("/api/upload", { method: "POST", body: formData }).then(async (res) => {
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        throw new Error(data.error || "Upload failed.");
      }
      return data;
    });
  }

  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open("POST", "/api/upload");
    xhr.responseType = "text";

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && event.total > 0) {
        const pct = Math.min(92, Math.max(4, Math.round((event.loaded / event.total) * 92)));
        onProgress(pct);
      }
    };

    xhr.onerror = () => reject(new Error("Network error while uploading file."));
    xhr.onabort = () => reject(new Error("Upload was cancelled."));

    xhr.onload = () => {
      let data = {};
      try {
        data = xhr.responseText ? JSON.parse(xhr.responseText) : {};
      } catch {
        data = {};
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        onProgress(100);
        resolve(data);
      } else {
        reject(new Error(data.error || "Upload failed."));
      }
    };

    xhr.send(formData);
  });
}

export async function deleteJob(jobId) {
  if (!jobId) return;
  try {
    await fetch(`/api/jobs/${encodeURIComponent(jobId)}`, { method: "DELETE" });
  } catch {
    // Best-effort cleanup; scheduled TTL handles expired jobs.
  }
}

export async function lookupContests(platform, date) {
  const endpoint =
    platform === "Codeforces"
      ? "/api/codeforces/contests"
      : platform === "LeetCode"
        ? "/api/leetcode/contests"
        : "/api/codechef/contests";

  const res = await fetch(`${endpoint}?date=${encodeURIComponent(date)}`);
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || `Failed to load ${platform} contests.`);
  }
  return data.contests || [];
}

export async function postJson(url, payload = {}) {
  const res = await fetch(url, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || "Request failed.");
  }
  return data;
}

export async function fetchJson(url) {
  const res = await fetch(url);
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || "Failed to fetch progress.");
  }
  return data;
}

export async function checkDownloadDuplicates(jobId, taskId) {
  const res = await fetch(
    `/api/jobs/${encodeURIComponent(jobId)}/download/${encodeURIComponent(taskId)}/duplicates`
  );
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || "Failed to check existing Excel headers.");
  }
  return data.duplicates || [];
}

export async function checkDownloadAllDuplicates(jobId, taskIds) {
  const qs = taskIds.map((id) => `taskIds=${encodeURIComponent(id)}`).join("&");
  const res = await fetch(`/api/jobs/${encodeURIComponent(jobId)}/download-all/duplicates?${qs}`);
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || "Failed to check existing Excel headers.");
  }
  return data.duplicates || [];
}

export async function downloadBlob(url, fallbackName) {
  const res = await fetch(url);
  if (!res.ok) {
    const errPayload = await res.json().catch(() => ({}));
    throw new Error(errPayload.error || "Download failed.");
  }
  const blob = await res.blob();
  const disposition = res.headers.get("Content-Disposition") || "";
  const match = disposition.match(/filename="([^"]+)"/);
  const downloadName = match ? match[1] : fallbackName;
  const skippedHeader = res.headers.get("X-Skipped-Contests") || "";
  const skippedContests = skippedHeader
    ? skippedHeader.split(" | ").map((s) => s.trim()).filter(Boolean)
    : [];
  const jobDeletedHeader = res.headers.get("X-Job-Deleted");
  const jobDeleted = jobDeletedHeader === null ? true : jobDeletedHeader !== "false";

  const blobUrl = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = blobUrl;
  link.download = downloadName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(blobUrl);
  return { downloadName, skippedContests, jobDeleted };
}
