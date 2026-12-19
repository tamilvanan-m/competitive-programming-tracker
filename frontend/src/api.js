export async function uploadWorkbook(file, selectedPlatforms) {
  const formData = new FormData();
  formData.append("file", file);
  selectedPlatforms.forEach((p) => formData.append("platforms", p));

  const res = await fetch("/api/upload", { method: "POST", body: formData });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new Error(data.error || "Upload failed.");
  }
  return data;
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

  const blobUrl = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = blobUrl;
  link.download = downloadName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(blobUrl);
  return downloadName;
}
