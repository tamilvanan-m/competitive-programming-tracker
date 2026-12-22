function waitMs(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function isRetryableStatus(status) {
  return status === 502 || status === 503 || status === 504;
}

function buildHttpErrorMessage(status, data, fallback) {
  const reqSuffix = data && data.requestId ? ` (Ref: ${data.requestId})` : "";
  if (data && typeof data.error === "string" && data.error.trim()) {
    return `${data.error}${reqSuffix}`;
  }
  if (data && typeof data.message === "string" && data.message.trim()) {
    return `${data.message}${reqSuffix}`;
  }
  if (status === 410) {
    return "This run expired or the server restarted. Please upload and fetch again.";
  }
  if (isRetryableStatus(status)) {
    return `Server is temporarily busy or waking up (HTTP ${status}). Please try again in a few seconds.`;
  }
  return status ? `${fallback} (HTTP ${status})` : fallback;
}

async function fetchWithTimeout(url, options = {}, timeoutMs = 60_000) {
  const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
  const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
  try {
    return await fetch(url, controller ? { ...options, signal: controller.signal } : options);
  } catch (err) {
    if (err?.name === "AbortError") {
      const timeoutErr = new Error("The request timed out after 60 seconds. Please try again.");
      timeoutErr.isTimeout = true;
      timeoutErr.isNetworkError = true;
      throw timeoutErr;
    }
    throw err;
  } finally {
    if (timer) {
      clearTimeout(timer);
    }
  }
}

function makeApiError(status, data, fallback) {
  const err = new Error(buildHttpErrorMessage(status, data, fallback));
  err.status = status;
  err.code = data?.code || "";
  err.requestId = data?.requestId || "";
  return err;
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
  const url = `/api/jobs/${encodeURIComponent(jobId)}/download/${encodeURIComponent(taskId)}/duplicates`;
  const retryDelaysMs = [1200, 2500];
  for (let attempt = 0; attempt <= retryDelaysMs.length; attempt++) {
    try {
      const res = await fetchWithTimeout(url, {}, 60_000);
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        if (isRetryableStatus(res.status) && attempt < retryDelaysMs.length) {
          await waitMs(retryDelaysMs[attempt]);
          continue;
        }
        throw makeApiError(res.status, data, "Could not check existing Excel headers.");
      }
      return data.duplicates || [];
    } catch (err) {
      if ((err?.name === "TypeError" || err?.isNetworkError) && attempt < retryDelaysMs.length) {
        await waitMs(retryDelaysMs[attempt]);
        continue;
      }
      throw err;
    }
  }
  return [];
}

export async function checkDownloadAllDuplicates(jobId, taskIds) {
  const qs = taskIds.map((id) => `taskIds=${encodeURIComponent(id)}`).join("&");
  const url = `/api/jobs/${encodeURIComponent(jobId)}/download-all/duplicates?${qs}`;
  const retryDelaysMs = [1200, 2500];
  for (let attempt = 0; attempt <= retryDelaysMs.length; attempt++) {
    try {
      const res = await fetchWithTimeout(url, {}, 60_000);
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        if (isRetryableStatus(res.status) && attempt < retryDelaysMs.length) {
          await waitMs(retryDelaysMs[attempt]);
          continue;
        }
        throw makeApiError(res.status, data, "Could not check existing Excel headers.");
      }
      return data.duplicates || [];
    } catch (err) {
      if ((err?.name === "TypeError" || err?.isNetworkError) && attempt < retryDelaysMs.length) {
        await waitMs(retryDelaysMs[attempt]);
        continue;
      }
      throw err;
    }
  }
  return [];
}

function parseDownloadFilename(disposition, fallbackName) {
  if (!disposition) return fallbackName;
  const utf8Match = disposition.match(/filename\*=UTF-8''([^;]+)/i);
  if (utf8Match && utf8Match[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim());
    } catch {
      // fall through
    }
  }
  const match = disposition.match(/filename="([^"]+)"/i) || disposition.match(/filename=([^;]+)/i);
  if (match && match[1]) {
    return match[1].trim().replace(/^"|"$/g, "");
  }
  return fallbackName;
}

export async function downloadBlob(url, fallbackName) {
  const retryDelaysMs = [1500, 3000];
  let lastError;
  for (let attempt = 0; attempt <= retryDelaysMs.length; attempt++) {
    try {
      const res = await fetchWithTimeout(url, {}, 60_000);
      if (!res.ok) {
        const errPayload = await res.json().catch(() => ({}));
        if (isRetryableStatus(res.status) && attempt < retryDelaysMs.length) {
          await waitMs(retryDelaysMs[attempt]);
          continue;
        }
        throw makeApiError(res.status, errPayload, "Download failed. Please try again.");
      }
      const blob = await res.blob();
      const disposition = res.headers.get("Content-Disposition") || "";
      const downloadName = parseDownloadFilename(disposition, fallbackName);
      const skippedHeader = res.headers.get("X-Skipped-Contests") || "";
      const skippedContests = skippedHeader
        ? skippedHeader.split(" | ").map((s) => s.trim()).filter(Boolean)
        : [];
      const jobDeletedHeader = res.headers.get("X-Job-Deleted");
      const jobDeleted = jobDeletedHeader === "true";

      const blobUrl = URL.createObjectURL(blob);
      const link = document.createElement("a");
      link.href = blobUrl;
      link.download = downloadName;
      link.rel = "noopener";
      document.body.appendChild(link);
      link.click();
      link.remove();
      // Delay revoking so mobile browsers finish reading the Blob into their download manager.
      setTimeout(() => URL.revokeObjectURL(blobUrl), 5000);
      return { downloadName, skippedContests, jobDeleted };
    } catch (err) {
      lastError = err;
      if ((err?.name === "TypeError" || err?.isNetworkError) && attempt < retryDelaysMs.length) {
        await waitMs(retryDelaysMs[attempt]);
        continue;
      }
      throw err;
    }
  }
  throw lastError;
}

export function exportRowsToCsv(headers, rows, filename) {
  const escape = (val) => {
    const s = val === null || val === undefined ? "" : String(val);
    return /[",\n\r]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
  };
  const lines = [headers.map(escape).join(",")];
  for (const row of rows) {
    lines.push(row.map(escape).join(","));
  }
  const blob = new Blob([lines.join("\r\n")], { type: "text/csv;charset=utf-8;" });
  const blobUrl = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = blobUrl;
  link.download = filename.endsWith(".csv") ? filename : `${filename}.csv`;
  document.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(blobUrl), 5000);
}
