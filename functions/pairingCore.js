const crypto = require("node:crypto");

const PENDING_TTL_MS = 30 * 60 * 1000;
const RATE_LIMIT_WINDOW_MS = 15 * 60 * 1000;
const RATE_LIMIT_MAX_ATTEMPTS = 5;

class PairingError extends Error {
  constructor(code, message) {
    super(message);
    this.code = code;
  }
}

function normalizePairingCode(raw) {
  if (typeof raw !== "string") {
    throw new PairingError("invalid-argument", "Enter a pairing code with at least 8 letters or numbers.");
  }
  const normalized = raw.trim().toUpperCase();
  if (normalized.length < 8) {
    throw new PairingError("invalid-argument", "Code must be at least 8 characters.");
  }
  if (normalized.length > 64 || !/^[A-Z0-9]+$/.test(normalized)) {
    throw new PairingError("invalid-argument", "Code may contain only letters and numbers (no spaces or symbols).");
  }
  return normalized;
}

function hashPairingCode(normalizedCode, pepper = process.env.PAIR_CODE_PEPPER || "together-pairing-domain-v1") {
  return crypto
    .createHmac("sha256", pepper)
    .update(`together-pair-v1:${normalizedCode}`)
    .digest("hex");
}

function generatePairId() {
  return "pair_" + crypto.randomBytes(16).toString("hex");
}

async function enforceRateLimit(store, uid, now) {
  const res = await store.recordRateLimitAttempt(uid, (current) => {
    if (!current || typeof current.windowStart !== "number" || now - current.windowStart >= RATE_LIMIT_WINDOW_MS) {
      return { windowStart: now, count: 1, lastAttemptAt: now };
    }
    if (current.count >= RATE_LIMIT_MAX_ATTEMPTS) {
      return undefined;
    }
    return { windowStart: current.windowStart, count: current.count + 1, lastAttemptAt: now };
  });
  if (!res.committed) {
    throw new PairingError("resource-exhausted", "Too many code attempts. Wait 15 minutes before trying again.");
  }
}

async function submitPairingCode(store, callerUid, rawCode, now = Date.now(), pepper) {
  if (!callerUid) {
    throw new PairingError("unauthenticated", "Sign in before entering a pairing code.");
  }
  const normalized = normalizePairingCode(rawCode);
  await enforceRateLimit(store, callerUid, now);

  const user = (await store.getUser(callerUid)) || {};
  if (user.pairId) {
    throw new PairingError("failed-precondition", "You are already paired. Unlink first to pair with someone else.");
  }

  const codeHash = hashPairingCode(normalized, pepper);
  let rejection = null;
  let outcome = null;

  const txResult = await store.claimCodeTransaction(codeHash, (current) => {
    if (current && (current.status === "completed" || current.status === "pairing")) {
      rejection = new PairingError("already-exists", "This code has already been used.");
      return undefined;
    }
    if (!current || (current.status === "pending" && current.expiresAt <= now)) {
      outcome = "waiting";
      return {
        status: "pending",
        firstUid: callerUid,
        createdAt: now,
        expiresAt: now + PENDING_TTL_MS
      };
    }
    if (current.status === "pending" && current.firstUid === callerUid) {
      outcome = "waiting";
      return {
        ...current,
        expiresAt: now + PENDING_TTL_MS
      };
    }
    if (current.status === "pending" && current.firstUid && current.firstUid !== callerUid) {
      outcome = "matched";
      return {
        ...current,
        status: "pairing",
        secondUid: callerUid
      };
    }
    rejection = new PairingError("aborted", "Could not process this code. Please try again.");
    return undefined;
  });

  if (!txResult.committed || !txResult.snapshot) {
    throw rejection || new PairingError("aborted", "Could not process this code. Please try again.");
  }

  if (outcome === "waiting") {
    if (user.pendingCodeHash && user.pendingCodeHash !== codeHash) {
      await store.clearPendingCodeIfOwned(user.pendingCodeHash, callerUid);
    }
    await store.setUserPendingCodeHash(callerUid, codeHash);
    return {
      status: "waiting",
      expiresAt: txResult.snapshot.expiresAt
    };
  }

  const firstUid = txResult.snapshot.firstUid;
  if (!firstUid || firstUid === callerUid) {
    await store.rollbackCodeToPending(codeHash, firstUid);
    throw new PairingError("invalid-argument", "Two distinct users must enter the code.");
  }

  const pairId = generatePairId();
  const claimFirst = await store.claimUserPairTransaction(firstUid, pairId);
  if (!claimFirst.committed) {
    // First user paired elsewhere; clear stale pending code and tell second user.
    await store.clearPendingCodeIfOwned(codeHash, firstUid);
    throw new PairingError("failed-precondition", "This code is no longer valid because the other user is already paired.");
  }

  const claimSecond = await store.claimUserPairTransaction(callerUid, pairId);
  if (!claimSecond.committed) {
    await store.releaseUserPairIfMatches(firstUid, pairId);
    await store.rollbackCodeToPending(codeHash, firstUid);
    throw new PairingError("failed-precondition", "You are already paired.");
  }

  await store.finalizePairFromCode({
    pairId,
    firstUid,
    secondUid: callerUid,
    codeHash,
    now
  });

  return {
    status: "paired",
    pairId,
    partnerUid: firstUid
  };
}

async function cancelPendingCode(store, callerUid) {
  if (!callerUid) throw new PairingError("unauthenticated", "Sign in first.");
  const user = await store.getUser(callerUid);
  const codeHash = user && user.pendingCodeHash;
  if (codeHash) {
    await store.clearPendingCodeIfOwned(codeHash, callerUid);
    await store.setUserPendingCodeHash(callerUid, null);
  }
  return { cancelled: true };
}

async function unlinkPair(store, callerUid) {
  if (!callerUid) throw new PairingError("unauthenticated", "Sign in first.");
  const user = await store.getUser(callerUid);
  const pairId = user && user.pairId;
  if (!pairId) return { unlinked: false };

  const pair = await store.getPair(pairId);
  const memberUids = pair && pair.members ? Object.keys(pair.members).filter((k) => pair.members[k] === true) : [callerUid];
  if (!memberUids.includes(callerUid)) {
    throw new PairingError("permission-denied", "You are not a member of this pair.");
  }
  await store.removePair(pairId, memberUids);
  return { unlinked: true };
}

module.exports = {
  PENDING_TTL_MS,
  RATE_LIMIT_WINDOW_MS,
  RATE_LIMIT_MAX_ATTEMPTS,
  PairingError,
  normalizePairingCode,
  hashPairingCode,
  submitPairingCode,
  cancelPendingCode,
  unlinkPair
};
