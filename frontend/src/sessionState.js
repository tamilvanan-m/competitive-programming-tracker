const SESSION_KEY = "cp-tracker-session-v1";
const THEME_KEY = "cp-tracker-theme";
const MAX_PERSISTED_FILE_BYTES = 2 * 1024 * 1024;

/**
 * Removes any legacy user data stored in localStorage (preserving only the UI theme)
 * and deletes any cp-tracker IndexedDB databases if present.
 */
export function cleanupLegacyBrowserUserData() {
  try {
    const keysToRemove = [];
    for (let i = 0; i < window.localStorage.length; i++) {
      const k = window.localStorage.key(i);
      if (k && k !== THEME_KEY && k.toLowerCase().includes("cp-tracker")) {
        keysToRemove.push(k);
      }
    }
    keysToRemove.forEach((k) => window.localStorage.removeItem(k));
  } catch {
    // Ignore storage errors.
  }

  try {
    if (window.indexedDB && typeof window.indexedDB.databases === "function") {
      window.indexedDB
        .databases()
        .then((dbs) => {
          (dbs || []).forEach((db) => {
            if (db?.name && db.name.toLowerCase().includes("cp-tracker")) {
              try {
                window.indexedDB.deleteDatabase(db.name);
              } catch {
                // Ignore delete errors.
              }
            }
          });
        })
        .catch(() => {});
    }
  } catch {
    // Ignore IndexedDB errors.
  }
}

/**
 * Loads the persisted run state for this browser tab from sessionStorage.
 * Returns null if missing, corrupt, or storage is blocked.
 */
export function loadSessionState() {
  try {
    const raw = window.sessionStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== "object") return null;
    return parsed;
  } catch {
    return null;
  }
}

/**
 * Persists run state (including uploaded file payload, preview rows, and fetched results)
 * to sessionStorage so reloads in the same tab recover seamlessly and closing the tab clears it.
 * Never uses localStorage or IndexedDB for user data.
 */
export function saveSessionState(state) {
  try {
    window.sessionStorage.setItem(SESSION_KEY, JSON.stringify(state));
    return { ok: true, quotaExceeded: false };
  } catch (err) {
    const isQuota =
      err?.name === "QuotaExceededError" ||
      err?.name === "NS_ERROR_DOM_QUOTA_REACHED" ||
      err?.code === 22 ||
      err?.code === 1014;
    return { ok: false, quotaExceeded: Boolean(isQuota) };
  }
}

/**
 * Removes persisted session state for this tab.
 */
export function clearSessionState() {
  try {
    window.sessionStorage.removeItem(SESSION_KEY);
  } catch {
    // Ignore storage errors.
  }
}

/**
 * Encodes an uploaded File (<= 2 MB) into a plain object suitable for sessionStorage.
 */
export function fileToSessionPayload(file) {
  return new Promise((resolve) => {
    if (!file || typeof FileReader === "undefined") {
      resolve(null);
      return;
    }
    if (file.size > MAX_PERSISTED_FILE_BYTES) {
      resolve(null);
      return;
    }
    const reader = new FileReader();
    reader.onload = () => {
      resolve({
        name: file.name,
        type: file.type || "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        size: file.size,
        dataUrl: typeof reader.result === "string" ? reader.result : "",
      });
    };
    reader.onerror = () => resolve(null);
    reader.readAsDataURL(file);
  });
}

/**
 * Reconstructs a real File object from a sessionStorage payload saved by fileToSessionPayload.
 */
export function sessionPayloadToFile(payload) {
  if (!payload || !payload.dataUrl || !payload.name) return null;
  try {
    const commaIdx = payload.dataUrl.indexOf(",");
    if (commaIdx < 0) return null;
    const base64 = payload.dataUrl.slice(commaIdx + 1);
    const binary = window.atob(base64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    const mime = payload.type || "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    return new File([bytes], payload.name, { type: mime });
  } catch {
    return null;
  }
}
