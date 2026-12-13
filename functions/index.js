const { onCall, HttpsError } = require("firebase-functions/v2/https");
const admin = require("firebase-admin");
const {
  PairingError,
  submitPairingCode: runSubmitPairingCode,
  cancelPendingCode: runCancelPendingCode,
  unlinkPair: runUnlinkPair
} = require("./pairingCore");

admin.initializeApp();

function toHttpsError(err) {
  if (err instanceof PairingError) {
    return new HttpsError(err.code, err.message);
  }
  return new HttpsError("internal", "Unexpected pairing error.");
}

function createRtdbStore(db) {
  return {
    async getUser(uid) {
      const snap = await db.ref(`users/${uid}`).get();
      return snap.exists() ? snap.val() : null;
    },
    async recordRateLimitAttempt(uid, updater) {
      const res = await db.ref(`rateLimits/${uid}`).transaction((current) => updater(current));
      return { committed: res.committed };
    },
    async claimCodeTransaction(codeHash, updater) {
      const res = await db.ref(`pairingCodes/${codeHash}`).transaction((current) => updater(current));
      return { committed: res.committed, snapshot: res.snapshot ? res.snapshot.val() : null };
    },
    async rollbackCodeToPending(codeHash, firstUid) {
      await db.ref(`pairingCodes/${codeHash}`).transaction((current) => {
        if (!current || current.status !== "pairing" || current.firstUid !== firstUid) return undefined;
        return {
          status: "pending",
          firstUid: current.firstUid,
          createdAt: current.createdAt,
          expiresAt: current.expiresAt
        };
      });
    },
    async clearPendingCodeIfOwned(codeHash, uid) {
      await db.ref(`pairingCodes/${codeHash}`).transaction((current) => {
        if (!current || current.status !== "pending" || current.firstUid !== uid) return undefined;
        return null;
      });
    },
    async setUserPendingCodeHash(uid, codeHash) {
      await db.ref(`users/${uid}/pendingCodeHash`).set(codeHash);
    },
    async claimUserPairTransaction(uid, pairId) {
      const res = await db.ref(`users/${uid}/pairId`).transaction((current) => {
        if (current) return undefined;
        return pairId;
      });
      return { committed: res.committed };
    },
    async releaseUserPairIfMatches(uid, pairId) {
      await db.ref(`users/${uid}/pairId`).transaction((current) => {
        if (current !== pairId) return undefined;
        return null;
      });
    },
    async finalizePairFromCode({ pairId, firstUid, secondUid, codeHash, now }) {
      const updates = {};
      updates[`pairs/${pairId}`] = {
        members: {
          [firstUid]: true,
          [secondUid]: true
        },
        createdAt: now
      };
      updates[`pairingCodes/${codeHash}`] = {
        status: "completed",
        completedAt: now
      };
      updates[`users/${firstUid}/pendingCodeHash`] = null;
      updates[`users/${secondUid}/pendingCodeHash`] = null;
      await db.ref().update(updates);
    },
    async getPair(pairId) {
      const snap = await db.ref(`pairs/${pairId}`).get();
      return snap.exists() ? snap.val() : null;
    },
    async removePair(pairId, memberUids) {
      const updates = {};
      updates[`pairs/${pairId}`] = null;
      memberUids.forEach((uid) => {
        updates[`users/${uid}/pairId`] = null;
      });
      await db.ref().update(updates);
    }
  };
}

exports.submitPairingCode = onCall(async (request) => {
  try {
    const uid = request.auth ? request.auth.uid : null;
    const code = request.data ? request.data.code : null;
    return await runSubmitPairingCode(createRtdbStore(admin.database()), uid, code);
  } catch (err) {
    throw toHttpsError(err);
  }
});

exports.cancelPendingCode = onCall(async (request) => {
  try {
    const uid = request.auth ? request.auth.uid : null;
    return await runCancelPendingCode(createRtdbStore(admin.database()), uid);
  } catch (err) {
    throw toHttpsError(err);
  }
});

exports.unlinkPair = onCall(async (request) => {
  try {
    const uid = request.auth ? request.auth.uid : null;
    return await runUnlinkPair(createRtdbStore(admin.database()), uid);
  } catch (err) {
    throw toHttpsError(err);
  }
});
