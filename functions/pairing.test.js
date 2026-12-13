const test = require("node:test");
const assert = require("node:assert/strict");
const {
  PENDING_TTL_MS,
  RATE_LIMIT_MAX_ATTEMPTS,
  PairingError,
  normalizePairingCode,
  hashPairingCode,
  submitPairingCode,
  cancelPendingCode,
  unlinkPair
} = require("./pairingCore");

function createMemoryStore(initialUsers = {}) {
  const db = {
    users: structuredClone(initialUsers),
    pairingCodes: {},
    rateLimits: {},
    pairs: {}
  };
  return {
    db,
    async getUser(uid) { return db.users[uid] ? structuredClone(db.users[uid]) : null; },
    async recordRateLimitAttempt(uid, updater) {
      const current = db.rateLimits[uid] ? structuredClone(db.rateLimits[uid]) : null;
      const next = updater(current);
      if (next === undefined) return { committed: false };
      db.rateLimits[uid] = structuredClone(next);
      return { committed: true };
    },
    async claimCodeTransaction(codeHash, updater) {
      const current = db.pairingCodes[codeHash] ? structuredClone(db.pairingCodes[codeHash]) : null;
      const next = updater(current);
      if (next === undefined) return { committed: false, snapshot: current };
      db.pairingCodes[codeHash] = structuredClone(next);
      return { committed: true, snapshot: structuredClone(next) };
    },
    async rollbackCodeToPending(codeHash, firstUid) {
      const cur = db.pairingCodes[codeHash];
      if (cur && cur.status === "pairing" && cur.firstUid === firstUid) {
        db.pairingCodes[codeHash] = { status: "pending", firstUid, createdAt: cur.createdAt, expiresAt: cur.expiresAt };
      }
    },
    async clearPendingCodeIfOwned(codeHash, uid) {
      const cur = db.pairingCodes[codeHash];
      if (cur && cur.status === "pending" && cur.firstUid === uid) {
        delete db.pairingCodes[codeHash];
      }
    },
    async setUserPendingCodeHash(uid, codeHash) {
      if (!db.users[uid]) db.users[uid] = {};
      if (codeHash == null) delete db.users[uid].pendingCodeHash;
      else db.users[uid].pendingCodeHash = codeHash;
    },
    async claimUserPairTransaction(uid, pairId) {
      if (!db.users[uid]) db.users[uid] = {};
      if (db.users[uid].pairId) return { committed: false };
      db.users[uid].pairId = pairId;
      return { committed: true };
    },
    async releaseUserPairIfMatches(uid, pairId) {
      if (db.users[uid] && db.users[uid].pairId === pairId) delete db.users[uid].pairId;
    },
    async finalizePairFromCode({ pairId, firstUid, secondUid, codeHash, now }) {
      db.pairs[pairId] = { members: { [firstUid]: true, [secondUid]: true }, createdAt: now };
      db.pairingCodes[codeHash] = { status: "completed", completedAt: now };
      delete db.users[firstUid].pendingCodeHash;
      delete db.users[secondUid].pendingCodeHash;
    },
    async getPair(pairId) { return db.pairs[pairId] ? structuredClone(db.pairs[pairId]) : null; },
    async removePair(pairId, memberUids) {
      delete db.pairs[pairId];
      for (const uid of memberUids) {
        if (db.users[uid]) delete db.users[uid].pairId;
      }
    }
  };
}

test("normalizes case-insensitively and hashes without storing raw codes", () => {
  assert.equal(normalizePairingCode("  sunset2026 "), "SUNSET2026");
  assert.equal(normalizePairingCode("SUNSET2026"), normalizePairingCode("SunSet2026"));
  assert.throws(() => normalizePairingCode("short7"), PairingError);
  assert.throws(() => normalizePairingCode("bad code!"), PairingError);
  const h1 = hashPairingCode("SUNSET2026");
  const h2 = hashPairingCode(normalizePairingCode("sunset2026"));
  assert.equal(h1, h2);
  assert.ok(!h1.includes("SUNSET"));
});

test("User A sunset2026 and User B SUNSET2026 pair automatically and reject User C", async () => {
  const store = createMemoryStore({ userA: {}, userB: {}, userC: {} });
  const now = 1_000_000;

  const resA = await submitPairingCode(store, "userA", "sunset2026", now);
  assert.equal(resA.status, "waiting");

  const resB = await submitPairingCode(store, "userB", "SUNSET2026", now + 2000);
  assert.equal(resB.status, "paired");
  assert.equal(resB.partnerUid, "userA");
  assert.equal(store.db.users.userA.pairId, resB.pairId);
  assert.equal(store.db.users.userB.pairId, resB.pairId);
  assert.deepEqual(Object.keys(store.db.pairs[resB.pairId].members).sort(), ["userA", "userB"]);

  // Third user entering the completed code is rejected with "This code has already been used."
  await assert.rejects(
    () => submitPairingCode(store, "userC", "sunset2026", now + 3000),
    (err) => err instanceof PairingError && err.message === "This code has already been used."
  );

  // Paired users cannot enter a second pair.
  await assert.rejects(
    () => submitPairingCode(store, "userA", "anothercode1", now + 4000),
    (err) => err instanceof PairingError && err.code === "failed-precondition"
  );
});

test("concurrent matching by User B and User C allows only one pair of two UIDs", async () => {
  const store = createMemoryStore({ userA: {}, userB: {}, userC: {} });
  const now = 5_000_000;
  await submitPairingCode(store, "userA", "moonlight99", now);

  const settled = await Promise.allSettled([
    submitPairingCode(store, "userB", "MOONLIGHT99", now + 50),
    submitPairingCode(store, "userC", "moonlight99", now + 50)
  ]);
  assert.equal(settled.filter((r) => r.status === "fulfilled").length, 1);
  assert.equal(settled.filter((r) => r.status === "rejected").length, 1);
  const pairId = settled.find((r) => r.status === "fulfilled").value.pairId;
  assert.equal(Object.keys(store.db.pairs[pairId].members).length, 2);
});

test("enforces rate limit and expires stale pending codes", async () => {
  const store = createMemoryStore({ userA: {}, userB: {} });
  const now = 10_000_000;

  await submitPairingCode(store, "userA", "expiredcode1", now);
  // After expiry, userB creates a fresh pending code instead of pairing with expired record.
  const resB = await submitPairingCode(store, "userB", "expiredcode1", now + PENDING_TTL_MS + 1);
  assert.equal(resB.status, "waiting");

  for (let i = 0; i < RATE_LIMIT_MAX_ATTEMPTS; i++) {
    await submitPairingCode(store, "userA", `ratelimit${i}x`, now + PENDING_TTL_MS + 10 + i);
  }
  await assert.rejects(
    () => submitPairingCode(store, "userA", "ratelimit99", now + PENDING_TTL_MS + 100),
    (err) => err instanceof PairingError && err.code === "resource-exhausted"
  );
});

test("cancelling pending code and unlinking clears pairing cleanly while keeping completed code burned", async () => {
  const store = createMemoryStore({ userA: {}, userB: {}, userC: {} });
  const now = 20_000_000;

  await submitPairingCode(store, "userA", "firstcode1", now);
  await cancelPendingCode(store, "userA");
  assert.equal(Object.keys(store.db.pairingCodes).length, 0);

  await submitPairingCode(store, "userA", "secondcode2", now + 1000);
  const paired = await submitPairingCode(store, "userB", "SECONDCODE2", now + 2000);
  await unlinkPair(store, "userA");
  assert.equal(store.db.users.userA.pairId, undefined);
  assert.equal(store.db.users.userB.pairId, undefined);
  assert.equal(store.db.pairs[paired.pairId], undefined);

  // Burned code remains permanently unusable even after unlink.
  await assert.rejects(
    () => submitPairingCode(store, "userC", "secondcode2", now + 3000),
    (err) => err instanceof PairingError && err.message === "This code has already been used."
  );
});
