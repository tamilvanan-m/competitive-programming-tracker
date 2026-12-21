function waitMs(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function isRetryableStatus(status) {
  return status === 502 || status === 503 || status === 504;
}

function buildHttpErrorMessage(status, data, fallback) {
  if (data && typeof data.error === "string" && data.error.trim()) {
    return data.error;
  }
  if (isRetryableStatus(status)) {
    return `Server is temporarily busy or waking up (HTTP ${status}). Please try again in a few seconds.`;
  }
  return status ? `${fallback} (HTTP ${status})` : fallback;
}

function uploadWorkbookOnce(filePayload, fileName, selectedPlatforms, onProgress, forceFetch = false) {
  const formData = new FormData();
  formData.append("file", filePayload, fileName);
  selectedPlatforms.forEach((p) => formData.append("platforms", p));

  if (forceFetch || typeof onProgress !== "function" || typeof XMLHttpRequest === "undefined") {
    return fetch("/api/upload", { method: "POST", body: formData })
      .then(async (res) => {
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
          const err = new Error(buildHttpErrorMessage(res.status, data, "Upload failed."));
          err.status = res.status;
          throw err;
        }
        if (typeof onProgress === "function") {
          onProgress(100);
        }
        return data;
      })
      .catch((err) => {
        if (err && typeof err.status === "number") {
          throw err;
        }
        const netErr = new Error("Network error while uploading file. Please check your connection or try again.");
        netErr.isNetworkError = true;
        throw netErr;
      });
  }

  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open("POST", "/api/upload");
    xhr.responseType = "text";
    xhr.timeout = 60_000;

    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && event.total > 0) {
        const pct = Math.min(92, Math.max(4, Math.round((event.loaded / event.total) * 92)));
        onProgress(pct);
      }
    };

    xhr.onerror = () => {
      const err = new Error("Network error while uploading file. Please check your connection or try again.");
      err.isNetworkError = true;
      reject(err);
    };
    xhr.ontimeout = () => {
      const err = new Error("Upload timed out while waiting for the server. Please try again.");
      err.isNetworkError = true;
      reject(err);
    };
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
        const err = new Error(buildHttpErrorMessage(xhr.status, data, "Upload failed."));
        err.status = xhr.status;
        reject(err);
      }
    };

    xhr.send(formData);
  });
}

export async function uploadWorkbook(file, selectedPlatforms, { onProgress } = {}) {
  // Materialize the picked file into an in-memory Blob once before uploading.
  // On Android Chrome / iOS Safari, files from Drive/WhatsApp/Files are lazy content-URI streams
  // that frequently fail XHR with network errors or ERR_UPLOAD_FILE_CHANGED on retries.
  let filePayload = file;
  const fileName = file?.name || "workbook.xlsx";
  if (file && typeof file.arrayBuffer === "function") {
    try {
      const buffer = await file.arrayBuffer();
      const mimeType =
        file.type || "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
      filePayload = new Blob([buffer], { type: mimeType });
    } catch {
      // Fall back to the original File object if the browser cannot buffer it.
    }
  }

  const retryDelaysMs = [1000, 2500];
  let lastError;
  for (let attempt = 0; attempt <= retryDelaysMs.length; attempt++) {
    try {
      // Fall back to fetch() automatically on retry for mobile browser compatibility.
      const useFetch = attempt >= 1;
      return await uploadWorkbookOnce(filePayload, fileName, selectedPlatforms, onProgress, useFetch);
    } catch (err) {
      lastError = err;
      const shouldRetry = err?.isNetworkError || isRetryableStatus(err?.status);
      if (!shouldRetry || attempt === retryDelaysMs.length) {
        throw err;
      }
      if (typeof onProgress === "function") {
        onProgress(10);
      }
      await waitMs(retryDelaysMs[attempt]);
    }
  }
  throw lastError;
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

  for (let attempt = 0; attempt <= 1; attempt++) {
    try {
      const res = await fetch(`${endpoint}?date=${encodeURIComponent(date)}`);
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        if (isRetryableStatus(res.status) && attempt === 0) {
          await waitMs(1500);
          continue;
        }
        throw new Error(buildHttpErrorMessage(res.status, data, `Failed to load ${platform} contests.`));
      }
      return data.contests || [];
    } catch (err) {
      if (attempt === 0 && err?.name === "TypeError") {
        await waitMs(1500);
        continue;
      }
      throw err;
    }
  }
}

export async function postJson(url, payload = {}) {
  for (let attempt = 0; attempt <= 1; attempt++) {
    try {
      const res = await fetch(url, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        if (isRetryableStatus(res.status) && attempt === 0) {
          await waitMs(1500);
          continue;
        }
        throw new Error(buildHttpErrorMessage(res.status, data, "Request failed."));
      }
      return data;
    } catch (err) {
      if (attempt === 0 && err?.name === "TypeError") {
        await waitMs(1500);
        continue;
      }
      throw err;
    }
  }
}

export async function fetchJson(url) {
  for (let attempt = 0; attempt <= 1; attempt++) {
    try {
      const res = await fetch(url);
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        if (isRetryableStatus(res.status) && attempt === 0) {
          await waitMs(1500);
          continue;
        }
        throw new Error(buildHttpErrorMessage(res.status, data, "Failed to fetch progress."));
      }
      return data;
    } catch (err) {
      if (attempt === 0 && err?.name === "TypeError") {
        await waitMs(1500);
        continue;
      }
      throw err;
    }
  }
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
